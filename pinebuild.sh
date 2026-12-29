#!/bin/bash
set -eu
out=$1
t=$2
kc=${KOTLIN_HOME:-../kotlinc}
"$kc/bin/kotlinc" -jvm-target 17 -classpath "$t/android.jar:$t/gson.jar:$t/zxing.jar" -d "$out/pine.jar" pine/*.kt java/LibraryView.java java/FileHistory.java
