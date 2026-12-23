#!/bin/sh
# Builds the APK without Gradle, using Ubuntu's packages:
#   apt install aapt apksigner zipalign dalvik-exchange android-sdk-platform-23 openjdk-21-jdk
set -e
cd "$(dirname "$0")"
JAR=/usr/lib/android-sdk/platforms/android-23/android.jar
SRC=app/src/main; OUT=build; VERSION="--min-sdk-version 23 --target-sdk-version 33 --version-code 11 --version-name 1.7.2"
rm -rf $OUT; mkdir -p $OUT/gen $OUT/classes
sed 's/<manifest /<manifest package="app.taproom" /' $SRC/AndroidManifest.xml > $OUT/AndroidManifest.xml
aapt package -f -m -J $OUT/gen -M $OUT/AndroidManifest.xml -S $SRC/res -I $JAR $VERSION -0 arsc -F $OUT/raw.apk
# Ubuntu's android.jar refers to these internal classes without containing them. They are only needed to compile.
mkdir -p $OUT/stubs/src $OUT/stubs/classes
for t in "class MenuBuilder { public interface Callback { } }" "interface MenuPresenter { interface Callback { } }"; do
    n=$(echo "$t" | cut -d' ' -f2)
    echo "package com.android.internal.view.menu; public $t" > $OUT/stubs/src/$n.java
done
javac -nowarn -Xlint:-options -source 8 -target 8 -bootclasspath $JAR -d $OUT/stubs/classes $OUT/stubs/src/*.java
javac -nowarn -Xlint:-options -source 8 -target 8 -bootclasspath $JAR:$OUT/stubs/classes -d $OUT/classes $(find $SRC/java $OUT/gen -name '*.java')
dalvik-exchange --dex --min-sdk-version=23 --output=$OUT/classes.dex $OUT/classes
(cd $OUT && aapt add raw.apk classes.dex >/dev/null)
zipalign -f -p 4 $OUT/raw.apk $OUT/aligned.apk
apksigner sign --ks taproom.jks --ks-pass env:TAPROOM_KEY_PASSWORD --min-sdk-version 23 --out $OUT/Taproom-1.7.2.apk $OUT/aligned.apk
echo "Built $OUT/Taproom-1.7.2.apk"
