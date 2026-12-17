# ClipEar - reglas R8 para el APK más pequeño posible.
# Los componentes del Manifest se conservan automáticamente (aapt2 rules).

-optimizationpasses 5
-allowaccessmodification
-repackageclasses ''
-overloadaggressively

# Quita comprobaciones de null de Kotlin (ahorra bytes y CPU).
-assumenosideeffects class kotlin.jvm.internal.Intrinsics {
    public static void checkNotNull(java.lang.Object);
    public static void checkNotNull(java.lang.Object, java.lang.String);
    public static void checkNotNullParameter(java.lang.Object, java.lang.String);
    public static void checkNotNullExpressionValue(java.lang.Object, java.lang.String);
    public static void checkParameterIsNotNull(java.lang.Object, java.lang.String);
    public static void checkExpressionValueIsNotNull(java.lang.Object, java.lang.String);
    public static void checkReturnedValueIsNotNull(java.lang.Object, java.lang.String);
    public static void checkFieldIsNotNull(java.lang.Object, java.lang.String);
}

# Quita logs.
-assumenosideeffects class android.util.Log {
    public static *** d(...);
    public static *** v(...);
    public static *** i(...);
}

# Sin información de depuración extra.
-dontwarn kotlin.**
-dontwarn org.jetbrains.annotations.**
