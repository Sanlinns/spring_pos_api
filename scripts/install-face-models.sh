#!/bin/sh
# Operator-invoked installation only. Never called by the application or tests.
set -eu
repository=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
destination=${1:-"$repository/models/face"}
commit=48b10fa505aeb51fbd127fc60a5c660040e823b7
mkdir -p -- "$destination"
destination=$(CDPATH= cd -- "$destination" && pwd -P)
temporary=
trap 'if [ -n "$temporary" ]; then rm -f -- "$temporary"; fi' EXIT HUP INT TERM

verify() {
    expected_hash=$1
    expected_bytes=$2
    candidate=$3
    [ "$(wc -c < "$candidate" | tr -d '[:space:]')" = "$expected_bytes" ] || return 1
    printf '%s  %s\n' "$expected_hash" "$candidate" | sha256sum --check --status
}

install_model() {
    folder=$1
    upstream=$2
    local_name=$3
    size=$4
    digest=$5
    target="$destination/$local_name"
    if [ -e "$target" ]; then
        verify "$digest" "$size" "$target" || { echo "Existing model checksum mismatch: $local_name" >&2; exit 1; }
    else
        temporary=$(mktemp "$destination/.face-model.XXXXXX")
        curl --fail --location --proto '=https' --tlsv1.2 --max-time 180 \
            "https://media.githubusercontent.com/media/opencv/opencv_zoo/$commit/models/$folder/$upstream" --output "$temporary"
        verify "$digest" "$size" "$temporary" || { echo 'Downloaded model failed integrity checks.' >&2; exit 1; }
        mv -n -- "$temporary" "$target"
        if [ -e "$temporary" ]; then rm -f -- "$temporary"; fi
        temporary=
        verify "$digest" "$size" "$target" || { echo 'Concurrent model installation mismatch.' >&2; exit 1; }
    fi
    for notice in LICENSE README.md; do
        temporary=$(mktemp "$destination/.face-notice.XXXXXX")
        curl --fail --location --proto '=https' --tlsv1.2 --max-time 60 \
            "https://raw.githubusercontent.com/opencv/opencv_zoo/$commit/models/$folder/$notice" --output "$temporary"
        mv -- "$temporary" "$destination/$folder-$notice"
        temporary=
    done
    printf 'Validated %s sha256=%s\n' "$local_name" "$digest"
}

install_model face_detection_yunet face_detection_yunet_2023mar.onnx face-detection.onnx 232589 \
    8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4
install_model face_recognition_sface face_recognition_sface_2021dec.onnx face-embedding.onnx 38696353 \
    0ba9fbfa01b5270c96627c4ef784da859931e02f04419c829e83484087c34e79
echo 'No PAD model/provider is installed. Face authentication remains unavailable.'
