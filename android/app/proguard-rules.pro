# MineSide - regles R8/ProGuard (release)

# Le code n'utilise ni reflection ni serialisation par nom, sauf AndroidX/Compose gere par
# les regles consommees des bibliotheques. On garde les points d'entree standards.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Modele de messages et enums references par nom dans les logs uniquement.
-keep class com.masira.mineside.protocol.** { *; }

# Coroutines / kotlinx
-dontwarn kotlinx.coroutines.**
-keepclassmembers class kotlinx.coroutines.** { volatile <fields>; }

# Compose
-dontwarn androidx.compose.**
