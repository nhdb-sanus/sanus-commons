# syntax=docker/dockerfile:1
# Production image. Every Java service uses the same file; only the port changes. First: mvn package

# 1. The jar is split into layers: a new version only ships the code, not the libraries.
FROM eclipse-temurin:21-jre-alpine AS layers
WORKDIR /build
COPY target/*.jar app.jar
RUN java -Djarmode=tools -jar app.jar extract --layers --destination out

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
COPY --from=layers /build/out/dependencies/ ./
COPY --from=layers /build/out/spring-boot-loader/ ./
COPY --from=layers /build/out/snapshot-dependencies/ ./
COPY --from=layers /build/out/application/ ./

# 2. Dry start, without database or network, to keep the classes already read (CDS). If it stops early, what was read is still used.
RUN SANUS_COUNTRY=KE DB_PASSWORD=unused timeout 150 java -XX:ArchiveClassesAtExit=app.jsa -Dspring.context.exit=onRefresh -Dspring.flyway.enabled=false -Dspring.jpa.hibernate.ddl-auto=none \
        -Dspring.jpa.properties.hibernate.boot.allow_jdbc_metadata_access=false -Dspring.jpa.database-platform=org.hibernate.dialect.PostgreSQLDialect \
        -jar app.jar > /tmp/cds.log 2>&1; \
    grep -E -m 3 'Started |APPLICATION FAILED|Application run failed' /tmp/cds.log; \
    rm -rf /tmp/* && test -s app.jsa

# 3. Files stay owned by root: the service can read them, not change them. The numbers are those of the cicd-gitops-service chart.
USER 100:101
EXPOSE @port@
# The chart overrides this value.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=65 -XX:+ExitOnOutOfMemoryError"
HEALTHCHECK --interval=15s --timeout=5s --retries=5 --start-period=60s CMD wget -q -O /dev/null http://127.0.0.1:@port@/actuator/health/liveness || exit 1
ENTRYPOINT ["java", "-XX:SharedArchiveFile=app.jsa", "-jar", "app.jar"]
