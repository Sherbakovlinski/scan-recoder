#!/bin/sh
# Проверка ядра без телефона и донгла. Нужен только JDK 17+.
set -e
cd "$(dirname "$0")"
out=$(mktemp -d)
javac -encoding UTF-8 -d "$out" ../app/src/main/java/app/radiopoisk/core/*.java SimTest.java
cp comb_173.txt "$out"
java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -cp "$out" SimTest
