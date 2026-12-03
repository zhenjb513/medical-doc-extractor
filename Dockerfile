# 分两个阶段：构建阶段要 JDK + Maven + 全部依赖，运行阶段只留 JRE。
# 好处是最终镜像里没有源码、没有 .m2、没有 Maven，体积和攻击面都小一档。
FROM maven:3.9.16-eclipse-temurin-17 AS build
WORKDIR /src
# 先只拷 pom 拉依赖，源码层改动不会让依赖缓存层失效
COPY pom.xml ./
RUN mvn -B -ntp dependency:go-offline
COPY src ./src
# 测试不在镜像里跑：CI 已经用 ./mvnw test 跑过，且构建机上没有 MySQL
RUN mvn -B -ntp -DskipTests package

FROM eclipse-temurin:17-jre AS runtime
WORKDIR /app
# OCR 走的是外部 tesseract 进程（OcrService 里 ProcessBuilder 起命令行），
# 不装它的话图片/扫描件那条路径只会返回空文本，所以这里连中文语言包一起装。
RUN apt-get update  && apt-get install -y --no-install-recommends tesseract-ocr tesseract-ocr-chi-sim  && rm -rf /var/lib/apt/lists/*
COPY --from=build /src/target/medical-doc-extractor-1.0.0.jar app.jar
# 抽取结果的落盘目录和标准答案目录，都可以用环境变量指到挂载卷上
ENV APP_UPLOAD_PATH=/app/uploads     APP_GROUND_TRUTH_PATH=/app/ground_truth
RUN mkdir -p /app/uploads
EXPOSE 8081
# 数据库一律用环境变量指过来：application.yml 里那个 localhost 在容器里指容器自己，
# 直连会启动失败（本机实测：把 SPRING_DATASOURCE_URL 指向不存在的库，服务端把库名原样回出来了）
ENV SPRING_PROFILES_ACTIVE=local
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
