#!/bin/sh
set -eu
cd "$(dirname "$0")"
jar=target/channel-insights-agent.jar
if [ ! -f "$jar" ] || [ -n "$(find src pom.xml -newer "$jar" -print -quit)" ]; then
  mvn -B -ntp clean verify
fi
exec java -Dfile.encoding=UTF-8 -jar "$jar" "$@"
