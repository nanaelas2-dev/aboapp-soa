FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /src
# contracts/ est copié pour que les tests de contrat SOAP (SoapContratTest) trouvent les WSDL
COPY contracts contracts
COPY gateway gateway
RUN mvn -B -f gateway/pom.xml package

FROM eclipse-temurin:17-jre
COPY --from=build /src/gateway/target/gateway-1.0.0.jar /app.jar
USER 1000
ENTRYPOINT ["java","-jar","/app.jar"]
