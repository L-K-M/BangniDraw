// Markers Hilt and AndroidX tools read on Android. Nothing processes them
// here; IosAppGraph constructs what Hilt would.
package androidx.annotation

@Retention(AnnotationRetention.SOURCE)
annotation class StringRes

@Retention(AnnotationRetention.SOURCE)
annotation class MainThread
