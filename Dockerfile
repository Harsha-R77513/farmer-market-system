FROM eclipse-temurin:21-jdk

WORKDIR /app

COPY Server.java .
RUN javac Server.java

COPY public ./public

EXPOSE 10000

CMD ["sh", "-c", "java Server"]
