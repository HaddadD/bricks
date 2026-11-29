# kotlinx.serialization keeps its generated serializers itself; the saved game's classes
# only need their companions kept.
-keepclassmembers class ca.wilsonlam.bricks.game.** {
    *** Companion;
}
-keepclasseswithmembers class ca.wilsonlam.bricks.game.** {
    kotlinx.serialization.KSerializer serializer(...);
}
