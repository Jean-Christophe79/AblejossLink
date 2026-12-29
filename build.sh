#!/bin/bash
# Fabrique « AblejossLink.app » : prépare une setlist de projets Ableton Live pour JossLink.
# Il faut un JDK 17+ (par défaut celui d'Android Studio, sinon JAVA_HOME). L'appli embarque son propre Java :
# elle se lance d'un double-clic, même sur un Mac sans Java.
set -euo pipefail
cd "$(dirname "$0")"

if [ -z "${JAVA_HOME:-}" ]; then
  JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
fi
export PATH="$JAVA_HOME/bin:$PATH"

NAME="AblejossLink"
VERSION=1.8

rm -rf build "$NAME.app"
mkdir -p build/classes

echo "→ Java"
javac -encoding UTF-8 -source 17 -target 17 -Xlint:-options -d build/classes \
  $(find shared src -name '*.java')

echo "→ JAR"
printf 'Main-Class: com.drumseq.app.Prep\n' > build/manifest.txt
cp icon/logo_256.png build/classes/logo.png
cp resources/live11.xml build/classes/
jar cfm build/ablejosslink.jar build/manifest.txt -C build/classes .

echo "→ Java embarqué"
if [ -d "$JAVA_HOME/jmods" ]; then
  # JDK complet : Java réduit au strict nécessaire
  jlink --add-modules java.base,java.desktop,java.prefs,java.xml \
    --strip-debug --no-header-files --no-man-pages --compress=zip-6 --output build/runtime
else
  # JDK sans jmods (celui d'Android Studio) : copie telle quelle
  cp -R "$JAVA_HOME" build/runtime
fi

echo "→ Application"
C="$NAME.app/Contents"
mkdir -p "$C/MacOS" "$C/Resources"
cp build/ablejosslink.jar "$C/Resources/"
cp -R build/runtime "$C/Resources/runtime"
cat > "$C/MacOS/AblejossLink" <<'SH'
#!/bin/bash
DIR="$(cd "$(dirname "$0")/../Resources" && pwd)"
exec "$DIR/runtime/bin/java" -Xdock:name="AblejossLink" -Xdock:icon="$DIR/icon.icns" \
  -Dapple.awt.application.name="AblejossLink" -jar "$DIR/ablejosslink.jar" "$@"
SH
chmod +x "$C/MacOS/AblejossLink"

# icône
ICONSET=build/icon.iconset
mkdir -p "$ICONSET"
for s in 16 32 128 256 512; do
  sips -z $s $s icon/logo_1024.png --out "$ICONSET/icon_${s}x${s}.png" >/dev/null
  d=$((s * 2))
  sips -z $d $d icon/logo_1024.png --out "$ICONSET/icon_${s}x${s}@2x.png" >/dev/null
done
iconutil -c icns "$ICONSET" -o "$C/Resources/icon.icns"

cat > "$C/Info.plist" <<PL
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>CFBundleName</key><string>$NAME</string>
  <key>CFBundleDisplayName</key><string>$NAME</string>
  <key>CFBundleIdentifier</key><string>io.github.jeanchristophe79.ablejosslink</string>
  <key>CFBundleVersion</key><string>$VERSION</string>
  <key>CFBundleShortVersionString</key><string>$VERSION</string>
  <key>CFBundlePackageType</key><string>APPL</string>
  <key>CFBundleExecutable</key><string>AblejossLink</string>
  <key>CFBundleIconFile</key><string>icon.icns</string>
  <key>LSMinimumSystemVersion</key><string>11.0</string>
  <key>NSHighResolutionCapable</key><true/>
</dict>
</plist>
PL

echo "✓ $NAME.app prête ($(du -sh "$NAME.app" | cut -f1))"
