###############################################################################
# Spring Boot API — только рантайм (JRE). JAR собирается на хосте/в CI.
#
# Почему так: сборка Maven внутри контейнера часто падает в корпоративной сети
# с SSL-инспекцией (PKIX / нет доверия к repo.maven.apache.org). Сборка снаружи
# использует доверенные сертификаты ОС/JDK разработчика.
#
# Перед docker compose build (обязательно clean, иначе в JAR может не попасть новый db/migration):
#   mvn -q clean package -DskipTests
#   Проверка: jar tf target/*-exec.jar | findstr V8__   (Windows) или grep V8__ (Linux/macOS)
###############################################################################
FROM eclipse-temurin:17-jre-alpine
WORKDIR /app
RUN addgroup -S spring && adduser -S spring -G spring
USER spring:spring
# Контекст сборки образа — корень репозитория (см. docker-compose: context: .)
COPY target/infra-advisor-backend-*-exec.jar /app/app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
