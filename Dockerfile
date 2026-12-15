# Bocho 앱 이미지 (화면 + API를 컨테이너 하나로)
# 빌드: docker compose -f docker-compose.server.yml build   (직접: docker build -t bocho-app .)
#
# 3단계로 나눠 만든다(멀티 스테이지). 앞 두 단계의 도구(Node, JDK, Gradle, 소스)는 최종 이미지에 들어가지 않는다.

# ① 화면 빌드: React → frontend/dist (HTML·JS·CSS 파일)
FROM node:24-alpine AS frontend
WORKDIR /frontend
# package*.json만 먼저 복사 → 의존성이 그대로면 npm ci 결과를 캐시에서 재사용
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY frontend/ ./
RUN npm run build

# ② 백엔드 빌드: 화면 파일을 static에 넣고 실행 jar 하나로 묶는다 (테스트는 CI에서 돌리므로 여기선 생략)
FROM eclipse-temurin:21-jdk AS backend
WORKDIR /build
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle gradle
# 빌드 스크립트만으로 의존성을 먼저 받아 둔다 → 소스만 바뀌면 이 층은 캐시 재사용
RUN sed -i 's/\r$//' gradlew && chmod +x gradlew && ./gradlew --no-daemon dependencies > /dev/null
COPY src src
COPY --from=frontend /frontend/dist src/main/resources/static
RUN ./gradlew --no-daemon bootJar -x test && cp build/libs/*-SNAPSHOT.jar app.jar

# ③ 실행: JRE만 (JDK·Gradle·Node 없음)
FROM eclipse-temurin:21-jre-alpine
# iputils = PING 모니터용 ping 명령, tzdata = Asia/Seoul 시간대, wget(기본 포함) = healthcheck
RUN apk add --no-cache iputils tzdata \
	&& addgroup -S bocho && adduser -S -G bocho bocho
ENV TZ=Asia/Seoul \
	JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=70 -XX:+ExitOnOutOfMemoryError"
WORKDIR /app
COPY --from=backend /build/app.jar app.jar
# root가 아닌 사용자로 실행. ping은 compose의 sysctls(net.ipv4.ping_group_range)로 권한 없이 ICMP를 보낸다
USER bocho
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
