package fr.younopub.tv

import android.app.Application
import android.os.Handler
import android.os.Looper
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        NewPipe.init(Http, Localization("fr", "FR"), ContentCountry("FR"))
        Store.init(this)
        if (isTouch) Item.thumbWidth = 640
        Phone.init(this)
    }
}

/** Exécution hors du thread principal, avec retour du résultat sur celui-ci. */
object Tasks {
    private val pool = Executors.newFixedThreadPool(4)
    private val main = Handler(Looper.getMainLooper())

    fun <T> run(work: () -> T, done: (Result<T>) -> Unit) {
        pool.execute {
            val result = runCatching(work)
            main.post { done(result) }
        }
    }

    /** Exécute sur le thread principal et attend le résultat. À appeler depuis un autre thread. */
    fun <T> onMain(work: () -> T): T {
        val task = FutureTask(work)
        main.post(task)
        return try {
            task.get()
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        }
    }

    /** Pour donner des nouvelles d'un travail en cours. */
    fun ui(work: () -> Unit) {
        main.post(work)
    }
}
