FROM eclipse-temurin:21-jdk-alpine AS build
WORKDIR /build
COPY --chmod=0755 mvnw ./mvnw
COPY .mvn/ .mvn/
COPY pom.xml .
RUN ./mvnw -B dependency:go-offline
COPY src/ src/
RUN ./mvnw -B -DskipTests package \
    && set -- target/chain-store-ops-*.jar \
    && test "$#" -eq 1 \
    && cp "$1" /build/app.jar

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN addgroup -S chainstore && adduser -S -G chainstore chainstore
COPY --from=build /build/app.jar /app/app.jar
USER chainstore
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75.0"
EXPOSE 8080
HEALTHCHECK --interval=10s --timeout=3s --start-period=30s --retries=5 \
    CMD wget -q -O /dev/null http://127.0.0.1:8080/actuator/health || exit 1
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
