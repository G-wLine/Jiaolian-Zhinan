FROM eclipse-temurin:17-jdk-jammy AS android-tools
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

# CNB docker:cache receives only this Dockerfile plus the synthetic public
# dependency fixture. Never COPY the release checkout, settings or credentials.
FROM android-tools AS dependency-seed
ENV GRADLE_USER_HOME=/tmp/public-gradle-home
WORKDIR /tmp/dummy-android
COPY .cnb/public-android-seed/ ./
RUN set -eu; \
    start=$(date +%s%3N); \
    gradle --no-daemon --console=plain --no-build-cache :app:testReleaseUnitTest :app:assembleRelease; \
    echo "JIAOLIAN_OCI_SEED_MS=$(( $(date +%s%3N)-start ))"; \
    cache="$GRADLE_USER_HOME/caches/modules-2"; \
    test -d "$cache/files-2.1"; \
    find "$cache" -type f \( -name '*.lock' -o -name 'gc.properties' \) -delete; \
    echo "JIAOLIAN_OCI_MODULES_BYTES=$(du -sb "$cache" | cut -f1)"

FROM android-tools AS runtime
COPY --from=dependency-seed /tmp/public-gradle-home/caches/modules-2 /opt/cnb-public-dependency-cache/modules-2
RUN printf '%s\n' 'public-maven-mirror-v2' > /opt/cnb-public-dependency-cache/seed-id \
    && chmod -R a-w /opt/cnb-public-dependency-cache
ENV GRADLE_RO_DEP_CACHE=/opt/cnb-public-dependency-cache
