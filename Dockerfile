# Stage 1: Build Vue 3.5 + PDF.js frontend workspace
FROM node:22-alpine AS web-builder
WORKDIR /web
COPY web/package.json ./
RUN npm install --no-audit --no-fund
COPY web/ ./
RUN npm run build

# Stage 2: Package self-contained Spring Boot 4.2 / JDK 25 backend with bundled frontend assets
FROM maven:3.9-eclipse-temurin-25 AS backend-builder
WORKDIR /build
COPY pom.xml ./
RUN mvn -B dependency:go-offline
COPY src ./src
COPY --from=web-builder /web/dist ./src/main/resources/static
RUN mvn -B -DskipTests package

# Stage 3: Slim Temurin 25 runtime image
FROM eclipse-temurin:25-jre
WORKDIR /app
RUN mkdir -p /app/data/courseware /app/models
COPY --from=backend-builder /build/target/deeptutor-pro-*.jar /app/app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-XX:+UseZGC", "-jar", "/app/app.jar"]
