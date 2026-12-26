#!/bin/sh
set -eu
TEST_ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
TEST_BUILD=$(mktemp -d)
trap 'rm -rf "$TEST_BUILD"' EXIT
javac -d "$TEST_BUILD" "$TEST_ROOT/app/src/main/java/org/tnet/android/PacketCodec.java" "$TEST_ROOT/app/src/main/java/org/tnet/android/TunnelConfig.java" "$TEST_ROOT/app/src/main/java/org/tnet/android/PinPad.java" "$TEST_ROOT/app/src/main/java/org/tnet/android/PendingExport.java" "$TEST_ROOT/tests/ProtocolTest.java" "$TEST_ROOT/tests/PinPadTest.java" "$TEST_ROOT/tests/PendingExportTest.java" "$TEST_ROOT/app/src/main/java/org/tnet/android/ConnectionSearch.java" "$TEST_ROOT/tests/ConnectionSearchTest.java"
java -cp "$TEST_BUILD" ProtocolTest
java -cp "$TEST_BUILD" PinPadTest
java -cp "$TEST_BUILD" PendingExportTest
java -cp "$TEST_BUILD" ConnectionSearchTest
