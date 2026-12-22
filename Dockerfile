FROM eclipse-temurin:21-jdk AS build

WORKDIR /app

COPY mvnw .
COPY .mvn .mvn
COPY pom.xml .

RUN chmod +x mvnw
RUN ./mvnw dependency:go-offline -B

COPY src src

RUN ./mvnw clean package -DskipTests


FROM eclipse-temurin:21-jre

WORKDIR /app

COPY --from=build /app/target/*.jar app.jar

ENV FACE_MODEL_DIRECTORY=/app/models/face

RUN mkdir -p /app/uploads /app/models/face

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "app.jar"]