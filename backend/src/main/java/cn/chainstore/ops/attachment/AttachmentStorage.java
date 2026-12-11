package cn.chainstore.ops.attachment;

import cn.chainstore.ops.common.ApiException;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;

import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.time.Duration;

@Component
class AttachmentStorage {

    private static final Logger LOG = LoggerFactory.getLogger(AttachmentStorage.class);
    private static final Duration CONNECTION_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration SOCKET_TIMEOUT = Duration.ofSeconds(30);
    private static final Duration ATTEMPT_TIMEOUT = Duration.ofSeconds(45);
    private static final Duration CALL_TIMEOUT = Duration.ofSeconds(90);

    private final String bucket;
    private final S3Client client;

    AttachmentStorage(@Value("${chainstore.storage.endpoint:}") String endpoint,
                      @Value("${chainstore.storage.region:us-east-1}") String region,
                      @Value("${chainstore.storage.bucket:}") String bucket,
                      @Value("${chainstore.storage.access-key:}") String accessKey,
                      @Value("${chainstore.storage.secret-key:}") String secretKey) {
        this.bucket = bucket;
        if (endpoint.isBlank() || bucket.isBlank() || accessKey.isBlank() || secretKey.isBlank()) {
            client = null;
            return;
        }
        client = S3Client.builder()
                .endpointOverride(URI.create(endpoint))
                .region(Region.of(region))
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKey, secretKey)))
                // 照片长度已知，使用普通请求体，便于兼容只支持固定长度上传的 S3 端点。
                .serviceConfiguration(configuration -> configuration.pathStyleAccessEnabled(true).chunkedEncodingEnabled(false))
                .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
                .responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED)
                .httpClientBuilder(UrlConnectionHttpClient.builder()
                        .connectionTimeout(CONNECTION_TIMEOUT)
                        .socketTimeout(SOCKET_TIMEOUT))
                .overrideConfiguration(configuration -> configuration
                        .apiCallAttemptTimeout(ATTEMPT_TIMEOUT)
                        .apiCallTimeout(CALL_TIMEOUT))
                .build();
    }

    void put(Attachment attachment, RequestBody body) {
        try {
            configuredClient().putObject(request -> request.bucket(bucket).key(attachment.objectKey())
                    .contentType(attachment.contentType()), body);
        } catch (SdkException | UncheckedIOException failure) {
            throw unavailable("上传", failure);
        }
    }

    InputStream open(Attachment attachment) {
        try {
            return configuredClient().getObject(request -> request.bucket(bucket).key(attachment.objectKey()));
        } catch (NoSuchKeyException failure) {
            throw ApiException.notFound("照片内容不存在");
        } catch (SdkException failure) {
            throw unavailable("读取", failure);
        }
    }

    // 附件登记失败时尝试清理尚未绑定的上传对象。
    void deleteUnregistered(Attachment attachment) {
        try {
            deleteOrphan(attachment.objectKey());
        } catch (SdkException failure) {
            LOG.warn("附件登记失败，未能清理对象 {}（{}）", attachment.objectKey(), failure.getClass().getSimpleName());
        }
    }

    boolean isConfigured() {
        return client != null;
    }

    void deleteOrphan(String objectKey) {
        try {
            configuredClient().deleteObject(request -> request.bucket(bucket).key(objectKey));
        } catch (NoSuchKeyException alreadyRemoved) {
            // 重试时对象可能已被上一次请求删除。
        }
    }

    private S3Client configuredClient() {
        if (client == null) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "尚未配置照片存储");
        }
        return client;
    }

    private ApiException unavailable(String action, RuntimeException failure) {
        LOG.warn("照片存储{}失败（{}）", action, failure.getClass().getSimpleName());
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "照片存储暂不可用，请稍后重试");
    }

    @PreDestroy
    void close() {
        if (client != null) {
            client.close();
        }
    }
}
