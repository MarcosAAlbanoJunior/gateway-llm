# ai-core (ADR-0001): build pelo Maven Wrapper, runtime só com o JRE 25.
# Os testes rodam no gate (./mvnw verify), não aqui.
FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN ./mvnw -q -B dependency:go-offline
COPY src/ src/
RUN ./mvnw -q -B -DskipTests package && cp target/ai-core-*.jar /src/ai-core.jar

FROM eclipse-temurin:25-jre
RUN useradd --system --uid 10001 aicore
USER aicore
WORKDIR /app
COPY --from=build /src/ai-core.jar ai-core.jar
EXPOSE 8090
ENTRYPOINT ["java", "-jar", "/app/ai-core.jar"]
