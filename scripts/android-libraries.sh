#!/bin/sh

blood_library_name() {
    digest=$(printf '%s:%s' "$1" "$2" | shasum -a 256 | cut -c 1-24)
    printf 'blood_%.40s_%s\n' "$2" "$digest"
}
