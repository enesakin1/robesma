# Roboesma release rules. keep is used because we rely on reflection-free
# libraries (OkHttp, Kotlin coroutines) and the Android JSON parser.
-keepattributes SourceFile,LineNumberTable
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
