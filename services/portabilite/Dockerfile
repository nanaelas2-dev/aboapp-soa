FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /src
COPY contracts contracts
COPY services/portabilite services/portabilite
RUN mvn -B -f services/portabilite/pom.xml package

FROM eclipse-temurin:17-jre
COPY --from=build /src/services/portabilite/target/portabilite-1.0.0.jar /app.jar
USER 1000
ENTRYPOINT ["java","-jar","/app.jar"]
