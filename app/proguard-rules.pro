# Only used when R8 is on, see isMinifyEnabled in build.gradle.kts. The libraries bring their own rules.

# Crash reports with real line numbers
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Gson finds the fields by name: the answers of the iTunes search, and the rules and blocks stored with a playlist
-keep class com.wittrplayer.app.data.repository.**$Itunes* { *; }
-keep class com.wittrplayer.app.data.local.entity.SmartPlaylistRule { *; }
-keep class com.wittrplayer.app.data.local.entity.SmartPlaylistBlock { *; }

# Stored by name, in playlists, the database and the settings
-keepclassmembers enum com.wittrplayer.app.** { *; }
