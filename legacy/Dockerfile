FROM maven:3.9-eclipse-temurin-8 AS build
WORKDIR /src
COPY . .
RUN mvn -B package

FROM tomcat:9.0-jdk8-temurin
COPY --from=build /src/target/abo.war /usr/local/tomcat/webapps/abo.war