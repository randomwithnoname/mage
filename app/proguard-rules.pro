# Keep attributes R8 might otherwise drop (used by reflection-y lookups and stack traces).
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod

# Compose and AndroidX ship their own consumer rules; nothing extra needed here.
