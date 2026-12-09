package cn.chainstore.ops.attachment;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
interface AttachmentMapper {

    void insert(Attachment attachment);

    Attachment find(@Param("id") String id);

    int claim(@Param("id") String id, @Param("storeId") String storeId, @Param("uploaderId") String uploaderId);
}
