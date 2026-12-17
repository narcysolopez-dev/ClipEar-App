# R8 conserva los componentes XML y aplica las reglas de Material y coroutines.
# TTS y MediaPlayer usan las interfaces del sistema directamente.
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*
-keepnames class kotlinx.coroutines.android.AndroidDispatcherFactory
