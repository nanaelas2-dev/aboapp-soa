FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /src
COPY . .
RUN mvn -B package

FROM eclipse-temurin:17-jre
COPY --from=build /src/target/gateway-1.0.0.jar /app.jar
USER 1000
ENTRYPOINT ["java","-jar","/app.jar"]
