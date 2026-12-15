#!/bin/sh
# POSIX generator for core/web_assets.h (used by OpenWrt SDK & Linux Makefile)
set -e
SCRIPT_DIR="$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)"
WEB_DIR="$SCRIPT_DIR/../web"
OUT="$SCRIPT_DIR/web_assets.h"

emit_file() {
    file="$1"
    sym="$2"
    len="$(wc -c < "$file" | tr -d ' ')"
    echo "static const unsigned char ${sym}[] = {"
    od -An -tx1 -v "$file" | awk '{ for (i=1; i<=NF; i++) printf "0x%s,", $i; printf "\n" }'
    echo "};"
    echo "static const size_t ${sym}_len = ${len};"
    echo ""
}

{
    echo "/* Auto-generated from web/ */"
    echo "#ifndef MS_WEB_ASSETS_H"
    echo "#define MS_WEB_ASSETS_H"
    echo "#include <stddef.h>"
    echo ""
    emit_file "$WEB_DIR/index.html"  ms_asset_index_html
    emit_file "$WEB_DIR/styles.css"  ms_asset_styles_css
    emit_file "$WEB_DIR/app.js"      ms_asset_app_js
    emit_file "$WEB_DIR/favicon.svg" ms_asset_favicon_svg
    echo "#endif"
} > "$OUT"
