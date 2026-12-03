#!/usr/bin/env bash
# Arma el zip de una entrega final (sol.final.vNN.zip) a partir del ultimo commit.
#
#   bash deploy/scripts/empaquetar-entrega.sh 04          # -> sol.final.v04.zip
#
# Usa `git archive`, asi que solo entra lo versionado y nada de lo ignorado
# (deploy/.env, node_modules, target...). Por .gitattributes tampoco entra
# datos-cliente/: la solucion se entrega sin la data historica/proyectada ni
# los bloqueos, que se suben en el sistema desplegado (Configuracion >
# Archivos del cliente). Haga commit de sus cambios antes de empaquetar.
set -euo pipefail

VERSION="${1:?Indique el numero de version, por ejemplo: 04}"
RAIZ="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$RAIZ"

if ! git diff --quiet || ! git diff --cached --quiet; then
  echo "Hay cambios sin commit: el zip solo incluye lo que esta en el ultimo commit." >&2
fi

SALIDA="sol.final.v${VERSION}.zip"
git archive --format=zip --prefix="sol.final.v${VERSION}/" -o "$SALIDA" HEAD

if unzip -l "$SALIDA" | grep -qE "datos-cliente/|/datos/(ventas|bloqueo)\."; then
  echo "ERROR: el zip incluye datos de ventas o bloqueos." >&2
  exit 1
fi
echo "Listo: $SALIDA ($(git log -1 --format='%h %s'))"
