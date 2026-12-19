FROM eclipse-temurin:21.0.13.1_2-jdk-noble@sha256:a14f6874e06bff96fbb3eba067a30fdb3581cf6ec59e1666b0e32b8635242138 AS build
WORKDIR /build
COPY deployment/merchant-receiver/MerchantReceiver.java .
RUN javac -d classes MerchantReceiver.java

FROM eclipse-temurin:21.0.13.1_2-jre-noble@sha256:db4cf61361c5cea7f09b6bbfecfc909f5be488e00f8fb03a17c4426df1e05a25
WORKDIR /receiver
COPY --from=build --chown=10001:10001 /build/classes ./classes
USER 10001:10001
EXPOSE 8090
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=50", "-cp", "/receiver/classes", "MerchantReceiver"]
