package ir.sajadrj.jadehyar

import android.app.Application
import dagger.hilt.android.HiltAndroidApp
import org.maplibre.android.MapLibre
import org.maplibre.android.module.http.HttpRequestImpl
import okhttp3.Cache
import okhttp3.OkHttpClient
import java.io.IOException
import java.util.concurrent.TimeUnit

@HiltAndroidApp
class JadehYarApp : Application() {
    override fun onCreate() {
        super.onCreate()
        MapLibre.getInstance(this)
        val client = OkHttpClient.Builder()
            .cache(Cache(cacheDir.resolve("online-map"), 64L * 1024 * 1024))
            .connectTimeout(7, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val request = chain.request().newBuilder()
                    .header("User-Agent","JadehYar/1.4 (Android; ir.sajadrj.jadehyar)")
                    .build()
                val host = request.url.host
                try {
                    chain.proceed(request).also {
                        if (BuildConfig.DEBUG && !it.isSuccessful && it.code != 304)
                            android.util.Log.d("JadehMap","$host HTTP ${it.code}")
                    }
                } catch (e: IOException) {
                    if (BuildConfig.DEBUG && !chain.call().isCanceled())
                        android.util.Log.d("JadehMap","$host ${e.javaClass.simpleName}")
                    throw e
                }
            }.build()
        HttpRequestImpl.setOkHttpClient(client)
    }
}