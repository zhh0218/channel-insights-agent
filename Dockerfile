FROM maven:3.9.11-eclipse-temurin-17 AS build
WORKDIR /workspace
COPY pom.xml .
COPY src/ ./src/
COPY eval/expected.csv eval/declines.csv ./eval/
RUN mvn -B -ntp verify

FROM eclipse-temurin:17-jre-jammy
WORKDIR /app
RUN mkdir /state && chown 10001:10001 /state
COPY --from=build /workspace/target/channel-insights-agent.jar /app/app.jar
ENV BIND_ADDRESS=0.0.0.0 PORT=8082 STATE_DIR=/state
USER 10001:10001
EXPOSE 8082
ENTRYPOINT ["java", "-Dfile.encoding=UTF-8", "-jar", "/app/app.jar"]
