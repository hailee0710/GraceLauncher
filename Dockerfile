# Build/test image for Grace Launcher: JDK 21 + Android SDK (Platform 37, Build Tools 36.1.0).
# Usage: scripts/docker-gradle.sh <gradle tasks...>
FROM eclipse-temurin:21-jdk

ARG CMDLINE_TOOLS_URL=https://dl.google.com/android/repository/commandlinetools-linux-17093898_latest.zip

ENV ANDROID_HOME=/opt/android-sdk \
    ANDROID_SDK_ROOT=/opt/android-sdk \
    GRADLE_USER_HOME=/root/.gradle \
    PATH=/opt/android-sdk/cmdline-tools/latest/bin:/opt/android-sdk/platform-tools:$PATH

RUN apt-get update \
 && apt-get install -y --no-install-recommends ca-certificates curl unzip git rsync \
 && rm -rf /var/lib/apt/lists/* \
 && mkdir -p "$ANDROID_HOME/cmdline-tools" \
 && curl -fsSL "$CMDLINE_TOOLS_URL" -o /tmp/cmdline-tools.zip \
 && unzip -q /tmp/cmdline-tools.zip -d "$ANDROID_HOME/cmdline-tools" \
 && mv "$ANDROID_HOME/cmdline-tools/cmdline-tools" "$ANDROID_HOME/cmdline-tools/latest" \
 && rm /tmp/cmdline-tools.zip \
 && yes | sdkmanager --licenses > /dev/null \
 && sdkmanager --install "platforms;android-37.0" "build-tools;36.1.0" "platform-tools" \
 && rm -rf "$ANDROID_HOME/.temp" "$ANDROID_HOME/.downloadIntermediates"

# The build runs as the host uid, not root: SDK tools such as aidl ship as 0744 and
# would otherwise be unreadable/unexecutable for anyone but their root owner.
RUN chmod -R a+rX "$ANDROID_HOME"

WORKDIR /work
