#!/usr/bin/env bash
# The Robolectric 4.16.1 resolver downloads SDKs inside test workers, outside
# Gradle's retry policy. Populate its Maven cache once on the hosted runner.
set -euo pipefail

repo=https://repo.maven.apache.org/maven2/org/robolectric/android-all-instrumented
cache="$HOME/.m2/repository/org/robolectric/android-all-instrumented"
download() {
  local result
  # A redirect body is not an artifact, even when curl considers it a success.
  result=$(curl --fail --silent --show-error --proto '=https' --connect-timeout 15 \
    --location --proto-redir '=https' --max-redirs 4 \
    --max-time 180 --retry 5 --retry-delay 15 --retry-max-time 300 \
    --write-out '%{response_code} bytes=%{size_download} redirects=%{num_redirects}' \
    --output "$2" "$1")
  printf '%s HTTP %s\n' "$2" "$result"
  [[ "$result" == '200 '* ]]
}

# API 34, 35 and the default target SDK 36, in that order.
for version in 14-robolectric-10818077-i7 15-robolectric-13954326-i7 16-robolectric-13921718-i7; do
  mkdir -p "$cache/$version"
  (
    cd "$cache/$version"
    for extension in pom jar; do
      file="android-all-instrumented-$version.$extension"
      url="$repo/$version/$file"
      download "$url.sha512" "$file.sha512"
      digest=$(tr -d '[:space:]' < "$file.sha512")
      [[ "$digest" =~ ^[[:xdigit:]]{128}$ ]] || { echo "Invalid SHA-512 for $file" >&2; exit 1; }
      download "$url" "$file.part"
      printf '%s  %s\n' "$digest" "$file.part" | sha512sum --check --strict
      mv "$file.part" "$file"
    done
  )
done
