#!/bin/bash
# Recopie dans shared/ le code de JossLink utilisé par AblejossLink (lecture des projets Ableton,
# conversion, format des morceaux et des setlists).
# Usage : ./sync_from_josslink.sh /chemin/vers/JossLink
set -euo pipefail
cd "$(dirname "$0")"
SRC="${1:?chemin du dépôt JossLink}/src/com/drumseq/app"
DST=shared/com/drumseq/app
mkdir -p "$DST"
for f in AlsProject AlsImport Song Pattern Kit Line Melody DrumMaps Trigger Setlist; do
  cp "$SRC/$f.java" "$DST/"
done
# Sequencer.java dépend d'Android : on n'en reprend que les constantes utilisées par le code partagé
{
  echo "package com.drumseq.app;"
  echo "/** Généré par sync_from_josslink.sh à partir de Sequencer.java de JossLink (constantes seulement). */"
  echo "final class Sequencer {"
  grep -E '^\s*public static final int (MIN_BPM|MAX_BPM|LAUNCH_)' "$SRC/Sequencer.java"
  echo "    private Sequencer() { }"
  echo "}"
} > "$DST/Sequencer.java"
echo "✓ shared/ à jour depuis $1"
