FROM commercecore/payment-service:local AS application
FROM eclipse-temurin:21.0.12.1_1-jdk-jammy@sha256:742daacb9316be4b6fc60258f6e4ac2a11882f6c597373c92290a57bfad0d2e0 AS compile
WORKDIR /compile
COPY --from=application /app/application.jar application.jar
RUN jar --extract --file application.jar
COPY infrastructure/system-tests/payment-fixture/*.java source/
RUN javac --release 21 -cp 'BOOT-INF/classes:BOOT-INF/lib/*' -d classes source/*.java && \
    jar --create --file fixture.jar -C classes .

FROM commercecore/payment-service:local AS payment-fixture
COPY --from=compile --chown=10001:10001 /compile/fixture.jar /app/system-fixture.jar
ENTRYPOINT ["java", "-Dloader.path=/app/system-fixture.jar", "-cp", "/app/application.jar", "org.springframework.boot.loader.launch.PropertiesLauncher"]

FROM payment-fixture AS stripe-fixture
ENTRYPOINT ["java", "-Dloader.path=/app/system-fixture.jar", "-Dloader.main=com.commercecore.payment.infrastructure.stripe.SystemStripeProvider", "-cp", "/app/application.jar", "org.springframework.boot.loader.launch.PropertiesLauncher"]
