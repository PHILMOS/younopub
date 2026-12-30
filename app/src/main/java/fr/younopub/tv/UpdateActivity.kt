package fr.younopub.tv

import android.app.Activity
import android.graphics.Typeface
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.StyleSpan
import android.view.View
import android.widget.TextView

/** Présente les nouveautés des versions à installer et lance l'installation. À jour, montre toutes les versions. */
class UpdateActivity : Activity() {
    private lateinit var title: TextView
    private lateinit var install: TextView
    private lateinit var status: TextView
    private lateinit var notes: TextView

    private val refresh = {
        val new = Updater.available
        val latest = Updater.latest
        val state = Updater.state
        title.text = when {
            new != null -> getString(R.string.update_title, new.name)
            latest != null -> getString(R.string.update_none, BuildConfig.VERSION_NAME)
            else -> getString(R.string.version, BuildConfig.VERSION_NAME)
        }
        notes.text = changes(new?.since(BuildConfig.VERSION_CODE) ?: latest?.since(0).orEmpty())

        val appeared = new != null && install.visibility != View.VISIBLE
        install.visibility = if (new == null) View.GONE else View.VISIBLE
        if (appeared) install.requestFocus()

        val unreachable = latest == null && !Updater.checking
        status.text = when {
            state is Updater.State.Downloading -> getString(R.string.update_downloading, state.percent)
            state is Updater.State.Confirming -> getString(R.string.update_confirm)
            state is Updater.State.Failed ->
                state.reason?.let { getString(R.string.update_failed, it) } ?: getString(R.string.update_unreachable)
            new != null -> getString(R.string.update_help)
            unreachable -> getString(R.string.update_unreachable)
            latest == null -> getString(R.string.update_checking)
            else -> ""
        }
        val failed = state is Updater.State.Failed || (unreachable && new == null)
        status.setTextColor(getColor(if (failed) R.color.error else R.color.text_dim))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_update)
        title = findViewById(R.id.title)
        install = findViewById(R.id.install)
        status = findViewById(R.id.status)
        notes = findViewById(R.id.notes)
        install.setOnClickListener { Updater.install(this) }
        // La télécommande ne s'arrête sur les nouveautés que s'il faut les faire défiler.
        findViewById<View>(R.id.changes).addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
            view.isFocusable = view.canScrollVertically(1) || view.canScrollVertically(-1)
        }
        Updater.check(force = true)
    }

    override fun onStart() {
        super.onStart()
        Updater.listeners += refresh
        refresh()
    }

    override fun onStop() {
        super.onStop()
        Updater.listeners -= refresh
    }

    private fun changes(versions: List<AppVersion>) = SpannableStringBuilder().apply {
        for (version in versions.filter { it.notes.isNotEmpty() }) {
            if (isNotEmpty()) append("\n\n")
            append(version.name, StyleSpan(Typeface.BOLD), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            append("\n").append(version.notes)
        }
    }
}
