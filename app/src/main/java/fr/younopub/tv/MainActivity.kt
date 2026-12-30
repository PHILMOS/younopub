package fr.younopub.tv

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import org.schabi.newpipe.extractor.Page

class MainActivity : Activity() {
    private lateinit var search: EditText
    private lateinit var quality: TextView
    private lateinit var title: TextView
    private lateinit var grid: GridView
    private lateinit var message: TextView
    private lateinit var progress: ProgressBar
    private lateinit var version: TextView

    private val adapter = CardAdapter()

    private class Screen(val title: String, val empty: String, val feed: Feed, val isHistory: Boolean = false)

    /** Écrans précédents, pour le bouton Retour. */
    private val back = ArrayList<Screen>()
    private var screen: Screen? = null
    private var next: Page? = null
    private var loading = false

    /** Incrémenté à chaque changement d'écran : écarte les réponses arrivées trop tard. */
    private var generation = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        search = findViewById(R.id.search)
        quality = findViewById(R.id.quality)
        title = findViewById(R.id.title)
        grid = findViewById(R.id.grid)
        message = findViewById(R.id.message)
        progress = findViewById(R.id.progress)

        setUpSearch()
        setUpQuality()
        setUpSponsors()
        setUpTabs()
        setUpGrid()

        if (Store.follows.isEmpty()) open(kiosk(R.string.tab_music, "trending_music"))
        else open(follows())
    }

    override fun onStart() {
        super.onStart()
        Updater.listeners += refreshVersion
        refreshVersion()
        Updater.check()
    }

    override fun onStop() {
        super.onStop()
        Updater.listeners -= refreshVersion
    }

    override fun onResume() {
        super.onResume()
        // Au retour du lecteur : barres de progression et historique à jour.
        screen?.takeIf { it.isHistory && !loading }?.let { adapter.replace(Store.history) }
        adapter.notifyDataSetChanged()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (back.isEmpty()) {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        } else {
            show(back.removeAt(back.lastIndex))
        }
    }

    // --- Mise en place ---

    private fun setUpSearch() {
        search.setOnEditorActionListener { _, action, event ->
            val submitted = action == EditorInfo.IME_ACTION_SEARCH || event != null
            val query = search.text.toString().trim()
            if (!submitted || query.isEmpty()) return@setOnEditorActionListener false
            val ime = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            ime.hideSoftInputFromWindow(search.windowToken, 0)
            open(Screen("« $query »", getString(R.string.empty_results), SearchFeed(query)))
            true
        }
    }

    private fun setUpQuality() {
        fun refresh() {
            quality.text = getString(R.string.quality, Store.maxHeight)
        }
        refresh()
        quality.setOnClickListener {
            val all = Store.QUALITIES
            Store.maxHeight = all[(all.indexOf(Store.maxHeight) + 1) % all.size]
            refresh()
        }
    }

    private fun setUpSponsors() {
        val sponsors = findViewById<TextView>(R.id.sponsors)
        fun refresh() {
            sponsors.setText(if (Store.skipSponsors) R.string.sponsors_skipped else R.string.sponsors_played)
        }
        refresh()
        sponsors.setOnClickListener {
            Store.skipSponsors = !Store.skipSponsors
            refresh()
        }
    }

    private fun setUpTabs() {
        addTab(R.string.tab_follows) { follows() }
        addTab(R.string.tab_history) {
            Screen(
                getString(R.string.tab_history),
                getString(R.string.empty_history),
                LocalFeed { Store.history },
                isHistory = true,
            )
        }
        addTab(R.string.tab_music) { kiosk(R.string.tab_music, "trending_music") }
        addTab(R.string.tab_gaming) { kiosk(R.string.tab_gaming, "trending_gaming") }
        addTab(R.string.tab_movies) { kiosk(R.string.tab_movies, "trending_movies_and_shows") }
        addTab(R.string.tab_live) { kiosk(R.string.tab_live, "live") }
        version = addButton { startActivity(Intent(this, UpdateActivity::class.java)) }
    }

    private val refreshVersion = {
        val new = Updater.available
        version.text =
            if (new == null) getString(R.string.version, BuildConfig.VERSION_NAME) else getString(R.string.update_button)
        version.setTextColor(getColor(if (new == null) R.color.text_dim else R.color.accent))
    }

    private fun addTab(label: Int, target: () -> Screen) {
        addButton { open(target()) }.setText(label)
    }

    private fun addButton(action: () -> Unit): TextView {
        val tabs = findViewById<LinearLayout>(R.id.tabs)
        val tab = TextView(this, null, 0, R.style.Tab)
        tab.setOnClickListener { action() }
        val density = resources.displayMetrics.density
        val params = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            (40 * density).toInt(),
        )
        params.marginEnd = (8 * density).toInt()
        tabs.addView(tab, params)
        return tab
    }

    private fun setUpGrid() {
        grid.adapter = adapter
        grid.setOnItemClickListener { _, _, position, _ -> select(adapter.getItem(position)) }
        grid.setOnItemLongClickListener { _, _, position, _ ->
            showMenu(adapter.getItem(position))
            true
        }
        grid.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: AbsListView, state: Int) = Unit
            override fun onScroll(view: AbsListView, first: Int, visible: Int, total: Int) {
                if (total > 0 && first + visible >= total - 8) loadMore()
            }
        })
    }

    // --- Navigation ---

    private fun follows() = Screen(
        getString(R.string.tab_follows),
        getString(R.string.empty_follows),
        LocalFeed { Store.follows },
    )

    private fun kiosk(label: Int, id: String) =
        Screen(getString(label), getString(R.string.empty_results), KioskFeed(id))

    private fun channel(item: Item) =
        Screen(item.title, getString(R.string.empty_results), ChannelFeed(item))

    private fun open(target: Screen) {
        val current = screen
        // Rouvrir le même onglet sert à réessayer : inutile de l'empiler.
        if (current != null && current.title != target.title) back.add(current)
        show(target)
    }

    private fun show(target: Screen) {
        screen = target
        next = null
        loading = true
        val request = ++generation
        title.text = target.title
        adapter.replace(emptyList())
        message.visibility = View.GONE
        progress.visibility = View.VISIBLE

        Tasks.run({ target.feed.first() }) { result ->
            if (request != generation || isDestroyed) return@run
            loading = false
            progress.visibility = View.GONE
            result.onSuccess { page ->
                next = page.next
                adapter.replace(page.items)
                if (page.items.isEmpty()) {
                    showMessage(target.empty)
                } else {
                    grid.setSelection(0)
                    grid.requestFocus()
                }
            }.onFailure {
                showMessage(getString(R.string.error, it.message ?: it.javaClass.simpleName))
            }
        }
    }

    private fun loadMore() {
        val page = next ?: return
        val current = screen ?: return
        if (loading) return
        loading = true
        val request = generation
        Tasks.run({ current.feed.more(page) }) { result ->
            if (request != generation || isDestroyed) return@run
            loading = false
            // En cas d'échec on arrête la pagination, ce qui est déjà affiché reste utilisable.
            next = result.getOrNull()?.next
            result.getOrNull()?.let { adapter.append(it.items) }
        }
    }

    private fun showMessage(text: String) {
        message.text = text
        message.visibility = View.VISIBLE
    }

    private fun select(item: Item) {
        if (item.isChannel) open(channel(item)) else PlayerActivity.start(this, item)
    }

    private fun showMenu(item: Item) {
        val actions = ArrayList<Pair<Int, () -> Unit>>()
        if (!item.isChannel) {
            actions += R.string.menu_play to {
                Store.clearProgress(item.url)
                PlayerActivity.start(this, item)
            }
        }
        if (item.authorUrl.isNotEmpty()) {
            val target = if (item.isChannel) item else Item.channel(item.authorUrl, item.author, item.thumb)
            val followed = Store.isFollowed(target.url)
            actions += R.string.menu_channel to { open(channel(target)) }
            actions += (if (followed) R.string.menu_unfollow else R.string.menu_follow) to {
                Store.toggleFollow(target)
            }
        }
        if (screen?.isHistory == true) {
            actions += R.string.menu_forget to {
                Store.removeFromHistory(item)
                adapter.replace(Store.history)
            }
            actions += R.string.menu_clear to {
                Store.clearHistory()
                adapter.replace(emptyList())
                showMessage(getString(R.string.empty_history))
            }
        }
        if (actions.isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle(item.title)
            .setItems(actions.map { getString(it.first) }.toTypedArray()) { _, which ->
                actions[which].second()
            }
            .show()
    }

    // --- Cartes ---

    private inner class CardAdapter : BaseAdapter() {
        private val items = ArrayList<Item>()

        fun replace(new: List<Item>) {
            items.clear()
            items.addAll(new)
            notifyDataSetChanged()
        }

        fun append(new: List<Item>) {
            val known = items.mapTo(HashSet()) { it.url }
            items.addAll(new.filter { known.add(it.url) })
            notifyDataSetChanged()
        }

        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView
                ?: LayoutInflater.from(parent.context).inflate(R.layout.item_card, parent, false)
            val item = items[position]
            Thumbs.load(item.thumb, view.findViewById<ImageView>(R.id.thumb))
            view.findViewById<TextView>(R.id.name).text = item.title
            view.findViewById<TextView>(R.id.author).text =
                if (item.isChannel) getString(R.string.channel) else item.author

            val badge = view.findViewById<TextView>(R.id.badge)
            badge.text = when {
                item.isLive -> getString(R.string.live)
                item.durationSec > 0 -> formatDuration(item.durationSec)
                else -> ""
            }
            badge.visibility = if (badge.text.isEmpty()) View.GONE else View.VISIBLE

            val percent = if (item.isChannel) 0 else Store.percent(item.url)
            val watched = view.findViewById<ProgressBar>(R.id.watched)
            watched.progress = percent
            watched.visibility = if (percent > 0) View.VISIBLE else View.GONE
            return view
        }
    }

    private fun formatDuration(seconds: Long): String {
        val h = seconds / 3600
        val m = seconds % 3600 / 60
        val s = seconds % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }
}
