#!/bin/bash
# Runs the driver against a simulated hub and TV. Needs Java and a folder of Groovy 3 jars
# (a Gradle 8 install has them in lib/): GROOVY_LIB=/opt/gradle/lib test/run.sh
cd "$(dirname "$0")" || exit 1
LIB=${GROOVY_LIB:-/opt/gradle/lib}
CP=$(ls "$LIB"/groovy-3*.jar "$LIB"/groovy-json*.jar "$LIB"/*asm*.jar "$LIB"/*antlr*.jar 2>/dev/null | tr '\n' ':')
[ -n "$CP" ] || { echo "no Groovy jars in $LIB (set GROOVY_LIB)"; exit 1; }
rm -rf out; mkdir out
java -cp "$CP" org.codehaus.groovy.tools.FileSystemCompiler -d out $(find src -name '*.groovy') || exit 1
java -Ddriver="$PWD/../samsung-tv-remote-local-v3.groovy" -cp "$CP:out" Sim | tee out/result.txt
! grep -q '^FAIL ' out/result.txt
