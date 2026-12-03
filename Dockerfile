FROM gradle:9.6.0-jdk21 AS build

WORKDIR /app

COPY settings.gradle.kts .
COPY build.gradle.kts .
COPY src ./src

RUN gradle shadowJar --no-daemon

FROM eclipse-temurin:21-jre

WORKDIR /app

COPY --from=build /app/build/libs/srandam-backend.jar app.jar

ENV PORT=10000

EXPOSE 10000

CMD ["java", "--add-modules=jdk.httpserver", "-jar", "app.jar"]
