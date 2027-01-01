# Rules for the release build (R8). kotlinx.serialization and AndroidX bring their own rules.

# Stack traces of a release build can be read again with the mapping file.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Workers and receivers are named in the manifest or by WorkManager; their libraries keep them. Nothing else here is
# found by name: routes and settings use kotlinx.serialization, which brings its own rules.
