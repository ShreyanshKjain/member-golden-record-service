FROM maven:3.10.2-eclipse-temurin-25 AS build
WORKDIR /app
COPY .mvn/settings-docker.xml .mvn/settings-docker.xml
COPY pom.xml ./
RUN mvn -B -q -s .mvn/settings-docker.xml dependency:go-offline
COPY src src
RUN mvn -B -q -s .mvn/settings-docker.xml package -DskipTests

FROM eclipse-temurin:25-jre
WORKDIR /app
COPY --from=build /app/target/*.jar app.jar
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=65 -XX:+UseSerialGC -XX:TieredStopAtLevel=1"
EXPOSE 8080
CMD ["sh", "-c", "java -jar app.jar --server.port=${PORT:-8080}"]
