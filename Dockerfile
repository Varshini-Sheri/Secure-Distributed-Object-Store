# Build stage: Maven builds the Spring Boot fat jar.
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /app
COPY pom.xml .
RUN mvn -q dependency:go-offline
COPY src ./src
RUN mvn -q clean package -DskipTests

# Run stage: JRE + the fat jar.
FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /app/target/verdictfs.jar app.jar

ENV SERVER_ID=0 SERVER_PORT=5000 N=5 M=3 F=1 \
    DATA_DIR=/app/data \
    SERVER_URLS=http://server0:5000,http://server1:5000,http://server2:5000,http://server3:5000,http://server4:5000

EXPOSE 5000
ENTRYPOINT ["java","-jar","app.jar"]
