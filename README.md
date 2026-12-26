# Ouch for Android

```kotlin
implementation("dev.ouch:ouch:0.4.0")

class App : Application() {
  override fun onCreate() { super.onCreate(); Ouch.start(this, "pk_test_…") }
}
OkHttpClient.Builder().addInterceptor(Ouch.okHttpInterceptor())
```

- Report button on every screen; shake to report; or `Ouch.showReport()`.
- Screenshots use PixelCopy (maps and video show) and black out password fields and views passed to `Ouch.markPrivate(view)`.
- The app's own logcat lines are attached. No dependencies; OkHttp is optional.
