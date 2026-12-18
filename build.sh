#!/bin/sh
# Builds the JAR without Maven, against the JARs of an installed API Manager pack. This guarantees the code is
# compiled against exactly the version (and update level) it will run on.
#
#   APIM_HOME=/opt/wso2am-4.5.0 ./build.sh
#
# Needs a JDK (11 or later) on the PATH. Override the compiler flags with JAVAC_OPTS if required.
set -eu

: "${APIM_HOME:?Set APIM_HOME to the API Manager installation directory}"
PLUGINS="$APIM_HOME/repository/components/plugins"
if [ ! -d "$PLUGINS" ]; then
    echo "Not an API Manager home: $PLUGINS does not exist" >&2
    exit 1
fi
if ! ls "$PLUGINS"/org.wso2.carbon.apimgt.impl_*.jar >/dev/null 2>&1; then
    echo "org.wso2.carbon.apimgt.impl_*.jar not found in $PLUGINS (is this a control-plane pack?)" >&2
    exit 1
fi

cd "$(dirname "$0")"
NAME=apim-multichannel-notifier-2.0.0
OUT=target
rm -rf "$OUT/classes"
mkdir -p "$OUT/classes"
find src/main/java -name '*.java' > "$OUT/sources.txt"

# shellcheck disable=SC2086
javac ${JAVAC_OPTS:---release 11} -encoding UTF-8 -nowarn -cp "$PLUGINS/*" -d "$OUT/classes" @"$OUT/sources.txt"
# The JAR is an OSGi bundle: its activator registers the identity notification handler.
jar cfm "$OUT/$NAME.jar" src/main/osgi/MANIFEST.MF -C "$OUT/classes" .

echo "Built $OUT/$NAME.jar"
echo "Copy it to <API-M_HOME>/repository/components/dropins on every control-plane node and restart."
echo "Remove the old apim-workflow-email-notifier JAR from repository/components/lib and dropins first."
