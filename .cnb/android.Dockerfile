FROM eclipse-temurin:17-jdk-jammy
SHELL ["/bin/bash", "-o", "pipefail", "-c"]
RUN apt-get update && apt-get install -y --no-install-recommends ca-certificates curl unzip python3 && rm -rf /var/lib/apt/lists/*
ENV ANDROID_HOME=/opt/android-sdk
ENV ANDROID_SDK_ROOT=/opt/android-sdk
ENV PATH="/opt/gradle-8.5/bin:/opt/android-sdk/build-tools/34.0.0:${PATH}"
RUN set -eu; \
    mkdir -p "$ANDROID_HOME/platforms" "$ANDROID_HOME/build-tools"; \
    curl -fsSL https://downloads.gradle.org/distributions/gradle-8.5-bin.zip -o /tmp/gradle.zip; \
    printf '%s  %s\n' "$(curl -fsSL https://downloads.gradle.org/distributions/gradle-8.5-bin.zip.sha256)" /tmp/gradle.zip | sha256sum -c -; \
    unzip -q /tmp/gradle.zip -d /opt; \
    curl -fsSL https://dl.google.com/android/repository/platform-34-ext7_r03.zip -o /tmp/platform.zip; \
    unzip -q /tmp/platform.zip -d "$ANDROID_HOME/platforms"; \
    curl -fsSL https://dl.google.com/android/repository/build-tools_r34-linux.zip -o /tmp/buildtools.zip; \
    unzip -q /tmp/buildtools.zip -d "$ANDROID_HOME/build-tools"; \
    mv "$ANDROID_HOME/build-tools/android-14" "$ANDROID_HOME/build-tools/34.0.0"; \
    rm /tmp/gradle.zip /tmp/platform.zip /tmp/buildtools.zip

# Formal release validates the checked-out commit before handling APKs.
RUN apt-get update && apt-get install -y --no-install-recommends git && rm -rf /var/lib/apt/lists/*
