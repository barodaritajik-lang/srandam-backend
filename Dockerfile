FROM gradle:8.10.2-jdk17 AS build

WORKDIR /app

COPY settings.gradle.kts .
COPY build.gradle.kts .
COPY Server.kt .

RUN mkdir -p src/main/kotlin
RUN cp Server.kt src/main/kotlin/Server.kt
RUN gradle shadowJar --no-daemon

FROM eclipse-temurin:17-jre

WORKDIR /app

COPY --from=build /app/build/libs/srandam-backend.jar app.jar

ENV PORT=10000

EXPOSE 10000

CMD ["java", "--add-modules=jdk.httpserver", "-jar", "app.jar"]
