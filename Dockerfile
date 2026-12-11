FROM maven:3.9.11-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
RUN mvn -B -ntp dependency:go-offline
COPY src src
RUN mvn -B -ntp package

FROM eclipse-temurin:21-jre-alpine
RUN adduser -D budget
WORKDIR /app
COPY --from=build /build/target/campaign-budget-1.0.0.jar app.jar
USER budget
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
