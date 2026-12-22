#!/usr/bin/env bash
# Builds dist/aether.war from this folder alone: no Eclipse, no IDE, no build tool.
#
#   ./build.sh            compile and package
#   ./build.sh clean      remove build/ and dist/
#
# The jars needed to compile are looked for in buildlib/, then in the Library folder beside the Projects
# folder ($ECLIPSE_LIBRARY overrides it), and are downloaded from Maven Central into buildlib/ when they are
# in neither. The JavaScript libraries of the pages (buildtools/libraries.txt) come from their public addresses the
# first time, checked by SHA-256. Only the SSH library can end up inside the war (BUNDLE_JSCH=1, the default); the servlet and
# WebSocket API jars are compile-only, every container brings its own.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"

RELEASE="${JAVA_RELEASE:-$(sed -n 's/^org.eclipse.jdt.core.compiler.codegen.targetPlatform=//p' .settings/org.eclipse.jdt.core.prefs 2>/dev/null)}"
RELEASE="${RELEASE:-11}"
BUNDLE_JSCH="${BUNDLE_JSCH:-1}"
MAVEN="https://repo1.maven.org/maven2"

if [ "${1:-}" = "clean" ]; then
  rm -rf build dist
  echo "cleaned"
  exit 0
fi

LIBRARY="${ECLIPSE_LIBRARY:-}"
if [ -z "$LIBRARY" ]; then
  for d in ../../Library "$HOME/eclipse/Library" "$HOME/Dropbox/eclipse/Library"; do
    if [ -d "$d" ]; then LIBRARY="$d"; break; fi
  done
fi

# need <file name> <maven path of its folder>: prints the jar's path
need() {
  local name="$1" found=""
  if [ -f "buildlib/$name" ]; then
    echo "buildlib/$name"
    return
  fi
  if [ -n "$LIBRARY" ]; then found="$(find -L "$LIBRARY" -name "$name" -print -quit 2>/dev/null || true)"; fi
  if [ -n "$found" ]; then
    echo "$found"
    return
  fi
  mkdir -p buildlib
  echo "downloading $name" >&2
  curl -fsSL -o "buildlib/$name.part" "$MAVEN/$2/$name"
  mv "buildlib/$name.part" "buildlib/$name"
  echo "buildlib/$name"
}

SERVLET_API="$(need jakarta.servlet-api-6.0.0.jar jakarta/servlet/jakarta.servlet-api/6.0.0)"
WEBSOCKET_API="$(need jakarta.websocket-api-2.1.1.jar jakarta/websocket/jakarta.websocket-api/2.1.1)"
WEBSOCKET_CLIENT_API="$(need jakarta.websocket-client-api-2.1.1.jar jakarta/websocket/jakarta.websocket-client-api/2.1.1)"
JSCH="$(need jsch-2.28.4.jar com/github/mwiede/jsch/2.28.4)"

CP="$SERVLET_API:$WEBSOCKET_API:$WEBSOCKET_CLIENT_API:$JSCH"

echo "java release $RELEASE"
rm -rf build
mkdir -p build/classes build/war dist
# The pages (*.jsp) become Java classes: no JSP engine is needed to run the war
java buildtools/PageCompiler.java src/main/webapp build/pages
find src/main/java build/pages -name '*.java' > build/sources.txt
javac --release "$RELEASE" -encoding UTF-8 -nowarn -cp "$CP" -d build/classes @build/sources.txt
echo "compiled $(wc -l < build/sources.txt) classes"
# The request handlers, for Aether.registerCommands
(cd build/classes/ing/aether/beans && ls *.class | grep -v '\$' | sed 's/\.class$//' > beans.list)

VERSION="$(git describe --tags --always --dirty 2>/dev/null || echo unknown)"
echo "$VERSION" > build/classes/ing/aether/version.txt

# The web application as it is in src/main/webapp, with freshly compiled classes instead of the IDE's
(cd src/main/webapp && tar cf - --exclude=./WEB-INF/classes --exclude=./WEB-INF/lib --exclude=.DS_Store --exclude='*.jsp' .) | (cd build/war && tar xf -)
# The JavaScript libraries: nothing is loaded from other sites while Aether runs
while read -r target sum address; do
  case "$target" in ''|'#'*) continue ;; esac
  file="buildlib/web/${address#https://}"
  if [ ! -f "$file" ]; then
    mkdir -p "$(dirname "$file")"
    echo "downloading ${address##*/}" >&2
    curl -fsSL -o "$file.part" "$address"
    mv "$file.part" "$file"
  fi
  if [ "$(sha256sum "$file" 2>/dev/null | cut -d' ' -f1 || true)" != "$sum" ] && [ "$(shasum -a 256 "$file" 2>/dev/null | cut -d' ' -f1 || true)" != "$sum" ]; then
    echo "$file is not the file buildtools/libraries.txt names (checksum); delete it and build again" >&2
    exit 1
  fi
  mkdir -p "$(dirname "build/war/resources/lib/$target")"
  cat "$file" >> "build/war/resources/lib/$target"
  case "$target" in *.js|*.css) echo >> "build/war/resources/lib/$target" ;; esac
done < buildtools/libraries.txt
mkdir -p build/war/WEB-INF/classes build/war/WEB-INF/lib
cp -R build/classes/. build/war/WEB-INF/classes/
if [ "$BUNDLE_JSCH" = "1" ]; then cp "$JSCH" build/war/WEB-INF/lib/; fi
# The launcher goes to the top of the war: it is what  java -jar aether.war  starts
find src/main/launcher -name '*.java' > build/launcher.txt
javac --release "$RELEASE" -encoding UTF-8 -nowarn -Xlint:-deprecation -d build/war @build/launcher.txt

cat > build/MANIFEST.MF <<MANIFEST
Manifest-Version: 1.0
Implementation-Title: aether.ing
Implementation-Version: $VERSION
Main-Class: ing.aether.launch.Launcher
MANIFEST
rm -f dist/aether.war build/war/META-INF/MANIFEST.MF
find build/war -mindepth 1 -type d -empty -delete
jar --create --file dist/aether.war --manifest build/MANIFEST.MF -C build/war .
echo "dist/aether.war  $(du -h dist/aether.war | cut -f1)  ($VERSION)"
