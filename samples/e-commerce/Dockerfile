# syntax=docker/dockerfile:1

FROM --platform=$BUILDPLATFORM node:26.13.1-slim AS eventcatalog-build
WORKDIR /eventcatalog
COPY eventcatalog/package.json eventcatalog/package-lock.json ./
RUN --mount=type=cache,target=/root/.npm npm ci --omit=dev
COPY eventcatalog/ ./
RUN npm run build

FROM nginx:1.30.8-alpine AS eventcatalog
COPY eventcatalog/nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=eventcatalog-build /eventcatalog/dist /usr/share/nginx/html

FROM --platform=$BUILDPLATFORM eclipse-temurin:25.0.5.1_2-jdk-noble AS app-build
WORKDIR /e-commerce
COPY gradlew settings.gradle build.gradle ./
COPY gradle gradle
COPY src/main src/main
RUN --mount=type=cache,target=/root/.gradle ./gradlew bootJar --no-daemon --quiet \
    && cp build/libs/e-commerce-*-SNAPSHOT.jar e-commerce.jar \
    && java -Djarmode=tools -jar e-commerce.jar extract --layers --launcher --destination extracted

FROM eclipse-temurin:25.0.5.1_2-jre-alpine AS app
WORKDIR /e-commerce
COPY --from=app-build /e-commerce/extracted/dependencies/ ./
COPY --from=app-build /e-commerce/extracted/spring-boot-loader/ ./
COPY --from=app-build /e-commerce/extracted/snapshot-dependencies/ ./
COPY --from=app-build /e-commerce/extracted/application/ ./
EXPOSE 8080
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
