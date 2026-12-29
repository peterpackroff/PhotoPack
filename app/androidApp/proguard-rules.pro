# Release builds only drop unused code and resources. Names are kept, so crash reports stay readable.
-dontobfuscate
# Ktor's optional logger is not part of the app.
-dontwarn org.slf4j.**
