package fr.younopub.tv

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.os.Bundle
import android.speech.RecognizerIntent
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.AbsListView
import android.widget.ArrayAdapter
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.GridView
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import kotlin.reflect.KMutableProperty0

class MainActivity : Activity() {
    private lateinit var search: EditText
    private lateinit var title: TextView
    private lateinit var grid: GridView
    private lateinit var message: TextView
    private lateinit var progress: ProgressBar
    private lateinit var version: TextView
    private lateinit var profile: TextView
    private lateinit var newsItem: View
    private lateinit var musicItem: View
    private lateinit var menu: SideMenu

    /** Seulement sur un téléphone, comme [dataFiles]. */
    private var touchMenu: TouchMenu? = null
    private var dataFiles: DataFiles? = null
    private lateinit var searchBar: View
    private lateinit var playlists: View
    private lateinit var filtersScroll: HorizontalScrollView
    private lateinit var filtersRow: LinearLayout

    private val adapter = CardAdapter()

    private class Screen(
        val title: String,
        val empty: String,
        val feed: Feed,
        /** Pour une liste gardée sur l'appareil : son contenu actuel. */
        val local: (() -> List<Item>)? = null,
        /** Les vidéos se lisent à la suite. */
        val isQueue: Boolean = false,
        /** La chaîne dont ce sont les vidéos. */
        val channel: Item? = null,
        val isSearch: Boolean = false,
        /** « Nouveautés » ou « Shorts ». */
        val news: News? = null,
        /** Le nom de la playlist importée dont ce sont les vidéos. */
        val playlist: String? = null,
        /** La rangée de boutons au-dessus de la grille. Relue après un changement. */
        val filters: () -> List<Filter> = { emptyList() },
        /** La clé du filtre choisi, ou du dernier touché s'ils se cumulent. */
        val filter: String? = null,
        /** Les filtres en cours. */
        val chosen: Set<String> = setOfNotNull(filter),
        /** Les cartes montrent le début de la description. */
        val hasSummaries: Boolean = false,
    )

    /** Les dernières vidéos des chaînes suivies ou de thèmes, choisis à part pour chaque sorte. */
    private enum class News(
        val title: Int,
        val empty: Int,
        val themes: Choices<Theme>,
        /** Les chaînes suivies s'ajoutent aux thèmes cochés. */
        val withFollows: KMutableProperty0<Boolean>,
    ) {
        VIDEOS(R.string.tab_news, R.string.empty_news, Store.themes, Store::followsWithThemes),
        SHORTS(R.string.tab_shorts, R.string.empty_shorts, Store.shortsThemes, Store::followsWithShorts),
    }

    /** Un bouton de la rangée : il remplace l'écran par un autre, qui a la même rangée. */
    private class Filter(val key: String, val label: String, val target: () -> Screen)

    /** Écrans précédents, pour le bouton Retour. */
    private val back = ArrayList<Screen>()
    private var screen: Screen? = null
    private var next: Page? = null
    private var loading = false

    private var columns = 1

    /** Incrémenté à chaque changement d'écran : écarte les réponses arrivées trop tard. */
    private var generation = 0
    private var suggestionRequest = 0

    /** À qui et à quand remonte ce qui est affiché. */
    private var shownProfile = 0
    private var shownChanges = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setScreen(R.layout.activity_main, R.layout.activity_main_touch)
        search = findViewById(R.id.search)
        title = findViewById(R.id.title)
        grid = findViewById(R.id.grid)
        message = findViewById(R.id.message)
        progress = findViewById(R.id.progress)
        menu = findViewById(R.id.menu)
        searchBar = findViewById(R.id.search_bar)
        filtersScroll = findViewById(R.id.filters_scroll)
        filtersRow = findViewById(R.id.filters)
        if (isTouch) {
            touchMenu = TouchMenu(findViewById(android.R.id.content), menu)
            dataFiles = DataFiles(this)
        }

        setUpSearch()
        setUpSuggestions()
        setUpVoice()
        setUpGrid()
        setUpMenu()
        WatchNext.sync(this)
        val chosen = WatchNext.chosen(intent)
        when {
            chosen != null -> PlayerActivity.start(this, chosen)
            savedInstanceState == null && Store.profiles.size > 1 -> chooseProfile(R.string.profile_who, Store.profiles)
        }
    }

    /** Une vidéo choisie sur l'accueil de la TV alors que l'application était déjà ouverte. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        WatchNext.chosen(intent)?.let { PlayerActivity.start(this, it) }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        fitColumns()
    }

    private val isShorts get() = screen?.news == News.SHORTS

    /** Une colonne sur un téléphone à la verticale, davantage à l'horizontale ou sur une tablette, et pour les Shorts. */
    private fun fitColumns() {
        val width = resources.configuration.screenWidthDp
        val wanted = when {
            !isTouch -> if (isShorts) 6 else 4
            isShorts -> (width / 180).coerceAtLeast(2)
            else -> (width / 280).coerceAtLeast(1)
        }
        if (wanted == columns) return
        val first = grid.firstVisiblePosition
        columns = wanted
        grid.numColumns = columns
        adapter.notifyDataSetChanged()
        grid.setSelection(first)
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
        refresh()
        adapter.notifyDataSetChanged()
    }

    /** Au retour sur cet écran, après un changement de profil ou un envoi du téléphone. */
    fun refresh() {
        val current = Store.profile
        profile.text = current.name
        val changed = shownChanges != Phone.changes
        shownChanges = Phone.changes
        when {
            shownProfile != current.id -> goHome()
            changed && screen?.news != null -> show(news(screen!!.news!!))
            else -> refreshLocal()
        }
    }

    /** Remet à jour une liste gardée sur l'appareil après un changement. */
    private fun refreshLocal() {
        val current = screen ?: return
        showFilters(current)
        val items = current.local?.invoke() ?: return
        if (loading) return
        adapter.replace(items)
        if (items.isEmpty()) showMessage(current.empty) else message.visibility = View.GONE
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (touchMenu?.isOpen == true) {
            touchMenu?.close()
        } else if (back.isNotEmpty()) {
            show(back.removeAt(back.lastIndex))
        } else if (!isTouch && !menu.isFocusInside) {
            menu.focus()
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    // --- Mise en place ---

    private fun setUpSearch() {
        search.setOnEditorActionListener { _, action, event ->
            val submitted = action == EditorInfo.IME_ACTION_SEARCH || event != null
            val query = search.text.toString().trim()
            if (!submitted || query.isEmpty()) return@setOnEditorActionListener false
            hideKeyboard()
            searchFor(query)
            true
        }
    }

    private val keyboard get() = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager

    private fun hideKeyboard() {
        keyboard.hideSoftInputFromWindow(search.windowToken, 0)
    }

    /** Dernières recherches, puis suggestions de YouTube pendant la frappe. Visibles tant que la recherche a le focus. */
    private fun setUpSuggestions() {
        val scroll = findViewById<View>(R.id.suggestions_scroll)
        val row = findViewById<LinearLayout>(R.id.suggestions)

        fun fill(texts: List<String>, clearable: Boolean) {
            row.removeAllViews()
            texts.forEach { text -> addButton(row) { searchFor(text) }.text = text }
            if (clearable && texts.isNotEmpty()) {
                addButton(row) {
                    Store.clearSearches()
                    search.requestFocus()
                    fill(emptyList(), clearable = false)
                }.apply {
                    setText(R.string.search_clear)
                    setTextColor(getColor(R.color.text_dim))
                }
            }
            // Un bouton court est tout entier au-dessus du menu : Android ne le voit pas à sa gauche.
            row.getChildAt(0)?.nextFocusLeftId = R.id.menu_search
            scroll.visibility = if (row.childCount > 0) View.VISIBLE else View.GONE
        }

        fun refresh() {
            val current = ++suggestionRequest
            val query = search.text.toString().trim()
            if (query.isEmpty()) return fill(Store.searches, clearable = true)
            // Une courte pause évite une requête par lettre.
            search.postDelayed({
                if (current != suggestionRequest) return@postDelayed
                Tasks.run({ ServiceList.YouTube.suggestionExtractor.suggestionList(query) }) { result ->
                    if (current == suggestionRequest && !isDestroyed) {
                        fill(result.getOrDefault(emptyList()).take(MAX_SUGGESTIONS), clearable = false)
                    }
                }
            }, 300)
        }

        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (search.hasFocus()) refresh()
            }
        })
        search.viewTreeObserver.addOnGlobalFocusChangeListener { old, new ->
            if (new === search) {
                if (old?.parent !== row) refresh()
            } else if (new != null && new.parent !== row) {
                hideSuggestions()
            }
        }
    }

    private fun hideSuggestions() {
        suggestionRequest++
        findViewById<View>(R.id.suggestions_scroll).visibility = View.GONE
    }

    private fun setUpVoice() {
        val voice = findViewById<View>(R.id.voice)
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_WEB_SEARCH)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, getString(R.string.search_hint))
        if (intent.resolveActivity(packageManager) == null) voice.visibility = View.GONE
        voice.setOnClickListener {
            @Suppress("DEPRECATION")
            runCatching { startActivityForResult(intent, VOICE) }.onFailure { voice.visibility = View.GONE }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (resultCode != RESULT_OK) return
        if (requestCode != VOICE) {
            data?.data?.let { dataFiles?.onResult(requestCode, it) }
            return
        }
        data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { searchFor(it) }
    }

    private fun searchFor(text: String) {
        val query = text.trim()
        if (query.isEmpty()) return
        Store.addSearch(query)
        search.setText(query)
        search.setSelection(query.length)
        if (isTouch) hideKeyboard()
        // Le focus attend les résultats sur la recherche, sans les suggestions.
        search.requestFocus()
        hideSuggestions()
        open(results(query))
    }

    /** Chaque appui sur OK passe à la valeur suivante, sans fermer la liste. */
    private fun showSettings() {
        fun line(label: Int, value: String) = "${getString(label)} : $value"
        fun lines() = listOf(line(R.string.setting_quality, "${Store.maxHeight}p")) +
            Skip.entries.map {
                line(it.setting, getString(if (Store.skips(it)) R.string.skip_on else R.string.skip_off))
            } +
            line(R.string.setting_autoplay, getString(if (Store.autoplay) R.string.on else R.string.off)) +
            getString(R.string.setting_styles) +
            getString(R.string.setting_themes)

        val lines = ArrayAdapter(this, android.R.layout.simple_list_item_1, lines().toMutableList())
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.settings)
            .setAdapter(lines, null)
            .show()
        dialog.listView.setOnItemClickListener { _, _, position, _ ->
            val skip = Skip.entries.getOrNull(position - 1)
            when {
                position == 0 -> {
                    val all = Store.QUALITIES
                    Store.maxHeight = all[(all.indexOf(Store.maxHeight) + 1) % all.size]
                }
                skip != null -> Store.setSkips(skip, !Store.skips(skip))
                position == lines.count - 2 -> {
                    dialog.dismiss()
                    return@setOnItemClickListener showChoices(R.string.setting_styles, Store.musicStyles)
                }
                position == lines.count - 1 -> {
                    dialog.dismiss()
                    return@setOnItemClickListener showChoices(R.string.setting_themes, Store.themes)
                }
                else -> Store.autoplay = !Store.autoplay
            }
            lines.setNotifyOnChange(false)
            lines.clear()
            lines.addAll(lines())
            lines.notifyDataSetChanged()
        }
    }

    /** Une rangée de boutons : OK sur l'un d'eux propose de le masquer ou de le déplacer. */
    private fun <T : Choice> showChoices(title: Int, choices: Choices<T>, selected: T? = null) {
        val all = choices.order
        val hidden = choices.hidden
        val names = all.map {
            "${getString(it.label)} : ${getString(if (it in hidden) R.string.choice_hidden else R.string.choice_shown)}"
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(title)
            .setItems(names.toTypedArray()) { _, which -> showChoice(title, choices, all[which]) }
            .show()
        if (selected != null) dialog.listView.setSelection(all.indexOf(selected))
    }

    private fun <T : Choice> showChoice(title: Int, choices: Choices<T>, choice: T) {
        val all = choices.order
        val at = all.indexOf(choice)
        fun moveTo(index: Int) {
            choices.order = (all - choice).toMutableList().apply { add(index, choice) }
        }
        val isHidden = choice in choices.hidden
        val actions = listOfNotNull(
            (if (isHidden) R.string.choice_show else R.string.choice_hide) to { choices.setHidden(choice, !isHidden) },
            (R.string.choice_first to { moveTo(0) }).takeIf { at > 0 },
            (R.string.choice_up to { moveTo(at - 1) }).takeIf { at > 0 },
            (R.string.choice_down to { moveTo(at + 1) }).takeIf { at < all.lastIndex },
        )
        AlertDialog.Builder(this)
            .setTitle(choice.label)
            .setItems(actions.map { getString(it.first) }.toTypedArray()) { _, which ->
                actions[which].second()
                val news = screen?.news
                when {
                    news != null -> show(news(news))
                    screen?.title == getString(R.string.tab_music) -> show(music())
                }
                showChoices(title, choices, choice)
            }
            .setOnCancelListener { showChoices(title, choices, choice) }
            .show()
    }

    // --- Profils ---

    private fun showProfiles() {
        val current = Store.profile
        val add = getString(R.string.profile_add) to { askName(R.string.profile_add, "") { Store.addProfile(it) } }
        val rename = getString(R.string.profile_rename, current.name) to {
            askName(R.string.profile_name, current.name) { Store.renameProfile(it) }
        }
        val delete = getString(R.string.profile_delete, current.name) to { confirmDelete(current) }
        val all = Store.profiles
        chooseProfile(R.string.profiles, all, listOfNotNull(add, rename, delete.takeIf { all.size > 1 }))
    }

    private fun chooseProfile(title: Int, all: List<Profile>, actions: List<Pair<String, () -> Unit>> = emptyList()) {
        val names = all.map { if (it == Store.profile) "${it.name}  ✓" else it.name }
        val dialog = AlertDialog.Builder(this)
            .setTitle(title)
            .setItems((names + actions.map { it.first }).toTypedArray()) { _, which ->
                val chosen = all.getOrNull(which)
                if (chosen != null) changeProfile { Store.switchTo(chosen) } else actions[which - all.size].second()
            }
            .show()
        dialog.listView.setSelection(all.indexOf(Store.profile))
    }

    private fun changeProfile(change: () -> Unit) {
        change()
        WatchNext.sync(this)
        refresh()
    }

    private fun askName(title: Int, name: String, done: (String) -> Unit) {
        val field = EditText(this)
        field.setSingleLine()
        field.filters = arrayOf(InputFilter.LengthFilter(20))
        field.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        field.setText(name)
        field.setSelection(field.length())
        val dialog = AlertDialog.Builder(this)
            .setTitle(title)
            .setView(field)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save) { _, _ ->
                field.text.toString().trim().takeIf { it.isNotEmpty() }?.let { changeProfile { done(it) } }
            }
            .create()
        field.requestFocus()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()
    }

    private fun confirmDelete(profile: Profile) {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.profile_delete, profile.name))
            .setMessage(R.string.profile_delete_help)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ -> changeProfile { Store.deleteProfile() } }
            .show()
    }

    private fun setUpMenu() {
        profile = menu.add(R.drawable.menu_profile, null) { showProfiles() }
        val searchItem = menu.add(R.drawable.menu_search, R.string.tab_search) { openSearch() }
        searchItem.id = R.id.menu_search
        // Sans résultats à droite. Android ne voit pas le champ : son curseur est sous le menu ouvert.
        menu.exit = search
        newsItem = addTab(R.drawable.menu_news, R.string.tab_news) { news(News.VIDEOS) }
        addTab(R.drawable.menu_shorts, R.string.tab_shorts) { news(News.SHORTS) }
        val followsItem = addTab(R.drawable.menu_channels, R.string.tab_follows) { follows() }
        val laterItem = addTab(R.drawable.menu_later, R.string.tab_later) {
            local(R.string.tab_later, R.string.empty_later, isQueue = true) { Store.later }
        }
        addTab(R.drawable.heart_outline, R.string.tab_favorites) {
            local(R.string.tab_favorites, R.string.empty_favorites, isQueue = true) { Store.favorites }
        }
        addTab(R.drawable.menu_playlists, R.string.tab_playlists) {
            local(R.string.tab_playlists, R.string.empty_my_playlists) { Store.playlists.map(Item::from) }
        }
        addTab(R.drawable.menu_history, R.string.tab_history) {
            local(R.string.tab_history, R.string.empty_history) { Store.history }
        }
        musicItem = addTab(R.drawable.menu_music, R.string.tab_music) { music() }
        addTab(R.drawable.menu_gaming, R.string.tab_gaming) { selection(R.string.tab_gaming, KioskFeed("trending_gaming")) }
        addTab(R.drawable.menu_movies, R.string.tab_movies) { selection(R.string.tab_movies, trailersFeed()) }
        addTab(R.drawable.menu_live, R.string.tab_live) { selection(R.string.tab_live, KioskFeed("live")) }
        menu.addSpace()
        val files = dataFiles
        if (files == null) {
            menu.add(R.drawable.menu_phone, R.string.phone) { startActivity(Intent(this, PhoneActivity::class.java)) }
        } else {
            menu.add(R.drawable.menu_data, R.string.data) { files.showMenu() }
        }
        menu.add(R.drawable.menu_settings, R.string.settings) { showSettings() }
        version = menu.add(R.drawable.menu_version, null) {
            startActivity(Intent(this, UpdateActivity::class.java))
        }
        // Un téléphone se quitte par son bouton d'accueil.
        if (!isTouch) menu.add(R.drawable.menu_quit, R.string.quit) { finishAndRemoveTask() }
        touchMenu?.apply {
            addShortcut(R.drawable.menu_news, R.string.tab_news, newsItem)
            addShortcut(R.drawable.menu_search, R.string.tab_search, searchItem)
            addShortcut(R.drawable.menu_channels, R.string.tab_follows, followsItem)
            addShortcut(R.drawable.menu_later, R.string.tab_later, laterItem)
        }

        goHome()
        if (isTouch) return
        // Une fois la fenêtre prête, sinon le focus est refusé.
        menu.post { if (!grid.hasFocus()) menu.focus() }
    }

    private fun goHome() {
        shownProfile = Store.profile.id
        (if (Store.follows.isEmpty() && Store.themes.chosen.isEmpty()) musicItem else newsItem).performClick()
    }

    private val refreshVersion = {
        val new = Updater.available
        version.text =
            if (new == null) getString(R.string.version, BuildConfig.VERSION_NAME) else getString(R.string.update_button)
        // La couleur signale la mise à jour même quand le menu est fermé.
        val color = ColorStateList.valueOf(getColor(if (new == null) R.color.text_dim else R.color.update))
        version.setTextColor(color)
        version.compoundDrawableTintList = color
    }

    private fun addTab(icon: Int, label: Int, target: () -> Screen): View {
        lateinit var item: View
        item = menu.add(icon, label) { openTab(item, target()) }
        return item
    }

    /** Retour ramène ensuite au menu, pas aux entrées visitées avant. */
    private fun openTab(item: View, target: Screen) {
        menu.select(item)
        back.clear()
        show(target)
    }

    private fun openSearch() {
        openTab(
            findViewById(R.id.menu_search),
            Screen(
                getString(R.string.tab_search),
                getString(R.string.empty_search),
                LocalFeed { emptyList() },
                isSearch = true,
            ),
        )
        search.text.clear()
        search.requestFocus()
        if (isTouch) search.post { keyboard.showSoftInput(search, 0) }
    }

    private fun addButton(row: LinearLayout, style: Int = R.style.Tab, action: () -> Unit): TextView {
        val tab = TextView(this, null, 0, style)
        tab.setOnClickListener { action() }
        val density = resources.displayMetrics.density
        val params = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            (40 * density).toInt(),
        )
        params.marginEnd = (8 * density).toInt()
        row.addView(tab, params)
        return tab
    }

    private fun setUpGrid() {
        grid.adapter = adapter
        fitColumns()
        grid.setOnItemClickListener { _, _, position, _ -> select(position) }
        playlists = findViewById(R.id.playlists)
        playlists.setOnClickListener { screen?.channel?.let { open(playlistsOf(it)) } }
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

    /** Les dernières vidéos des chaînes suivies, ou de tous les thèmes cochés. [pressed] : comme pour [music]. */
    private fun news(news: News, pressed: String? = null): Screen {
        val themes = news.themes.chosen
        val withFollows = themes.isEmpty() || news.withFollows.get()
        val chosen = listOfNotNull(FOLLOWS.takeIf { withFollows }) + themes.map { it.name }
        val channels = ((if (withFollows) Store.follows else emptyList()) + themes.flatMap { it.channels })
            .distinctBy { it.url }
        val isShorts = news == News.SHORTS
        return Screen(
            getString(news.title),
            getString(news.empty),
            if (isShorts) shortsFeed(channels) else NewsFeed(channels),
            isQueue = isShorts,
            news = news,
            filters = { newsFilters(news) },
            filter = pressed ?: chosen.first(),
            chosen = chosen.toSet(),
            hasSummaries = !isShorts,
        )
    }

    /** Cocher un thème remplace les chaînes suivies ; « Mes chaînes » les ajoute aux thèmes. */
    private fun newsFilters(news: News) = listOf(
        Filter(FOLLOWS, getString(R.string.tab_follows)) {
            news.withFollows.set(news.themes.chosen.isNotEmpty() && !news.withFollows.get())
            news(news, FOLLOWS)
        },
    ) + news.themes.shown.map { theme ->
        Filter(theme.name, getString(theme.label)) {
            news.themes.toggle(theme)
            if (news.themes.chosen.isEmpty()) news.withFollows.set(false)
            news(news, theme.name)
        }
    }

    private fun follows(): Screen {
        val read = { Store.follows }
        return Screen(
            getString(R.string.tab_follows),
            getString(R.string.empty_follows),
            LocalFeed(read),
            local = read,
            filters = ::channelFilters,
            filter = ALL_CHANNELS,
            hasSummaries = true,
        )
    }

    /** Pour passer d'une chaîne suivie à l'autre. */
    private fun channelFilters(): List<Filter> {
        val channels = Store.follows
        if (channels.isEmpty()) return emptyList()
        return listOf(Filter(ALL_CHANNELS, getString(R.string.filter_all)) { follows() }) +
            channels.map { Filter(it.url, it.title) { channel(it, isBrowsing = true) } }
    }

    private fun local(label: Int, empty: Int, isQueue: Boolean = false, read: () -> List<Item>) =
        Screen(getString(label), getString(empty), LocalFeed(read), local = read, isQueue = isQueue)

    /** Le top 100, ou les vidéos de tous les styles choisis. [pressed] : le bouton qui vient d'être touché. */
    private fun music(pressed: String? = null): Screen {
        val styles = Store.musicStyles.chosen
        val chosen = if (styles.isEmpty()) setOf(TOP_MUSIC) else styles.map { it.name }.toSet()
        return Screen(
            getString(R.string.tab_music),
            getString(R.string.empty_results),
            if (styles.isEmpty()) musicFeed() else StylesFeed(styles),
            filters = ::musicFilters,
            filter = pressed ?: chosen.first(),
            chosen = chosen,
        )
    }

    /** Chaque style s'ajoute aux autres ou s'en retire ; le top 100 les retire tous. */
    private fun musicFilters() = listOf(
        Filter(TOP_MUSIC, getString(R.string.music_top)) {
            Store.musicStyles.chosen = emptyList()
            music(TOP_MUSIC)
        },
    ) + Store.musicStyles.shown.map { style ->
        Filter(style.name, getString(style.label)) {
            Store.musicStyles.toggle(style)
            music(style.name)
        }
    }

    private fun results(query: String, chosen: Set<SearchFilter> = emptySet(), pressed: String = NO_FILTER): Screen {
        val all = listOf(Filter(NO_FILTER, getString(R.string.search_all)) { results(query) }) +
            SearchFilter.entries.map { filter ->
                Filter(filter.name, getString(filter.label)) {
                    results(query, SearchFilter.toggle(chosen, filter), filter.name)
                }
            }
        return Screen(
            "« $query »",
            getString(R.string.empty_results),
            SearchFeed(query, chosen),
            isSearch = true,
            filters = { all },
            filter = pressed,
            chosen = if (chosen.isEmpty()) setOf(NO_FILTER) else chosen.map { it.name }.toSet(),
        )
    }

    private fun selection(label: Int, feed: Feed) =
        Screen(getString(label), getString(R.string.empty_results), feed)

    /** [isBrowsing] : depuis « Mes chaînes », dont la rangée de chaînes reste affichée. */
    private fun channel(item: Item, isBrowsing: Boolean = screen?.filter == ALL_CHANNELS) = Screen(
        item.title,
        getString(R.string.empty_results),
        ChannelFeed(item),
        channel = item,
        filters = if (isBrowsing) ::channelFilters else ({ emptyList() }),
        filter = item.url.takeIf { isBrowsing },
        hasSummaries = true,
    )

    private fun playlistsOf(channel: Item) = Screen(
        getString(R.string.playlists_of, channel.title),
        getString(R.string.empty_playlists),
        ChannelFeed(channel, ChannelTabs.PLAYLISTS),
    )

    private fun playlist(item: Item): Screen {
        val empty = getString(R.string.empty_results)
        if (!item.isImported) return Screen(item.title, empty, PlaylistFeed(item), isQueue = true)
        val read = { Store.playlist(item.title) }
        return Screen(item.title, empty, LocalFeed(read), local = read, isQueue = true, playlist = item.title)
    }

    private fun open(target: Screen) {
        val current = screen
        // Rouvrir le même onglet sert à réessayer : inutile de l'empiler.
        if (current != null && current.title != target.title) back.add(current)
        show(target)
    }

    /** La rangée n'est refaite que si son contenu change : elle garde ainsi sa position et le focus. */
    private fun showFilters(target: Screen) {
        val filters = target.filters()
        val labels = filters.map { it.key to it.label }
        if (filtersRow.tag != labels) {
            filtersRow.tag = labels
            filtersRow.removeAllViews()
            filters.forEach { filter ->
                val button = addButton(filtersRow, R.style.Filter) { choose(filter.key) }
                button.id = View.generateViewId()
                button.text = filter.label
            }
        }
        filtersScroll.visibility = if (filters.isEmpty()) View.GONE else View.VISIBLE
        // Un bouton court est tout entier au-dessus du menu : Android ne le voit pas à sa gauche.
        filtersRow.getChildAt(0)?.nextFocusLeftId = menu.selectedId
        filters.forEachIndexed { i, filter -> filtersRow.getChildAt(i).isActivated = filter.key in target.chosen }

        val chosen = filtersRow.getChildAt(filters.indexOfFirst { it.key == target.filter })
        // « Haut » depuis la grille mène au choix en cours, pas au bouton le plus proche.
        grid.nextFocusUpId = chosen?.id ?: View.NO_ID
        if (chosen != null) filtersScroll.post {
            filtersScroll.smoothScrollTo(chosen.left - (filtersScroll.width - chosen.width) / 2, 0)
        }
    }

    /** Sans vidéos où aller, la rangée reste atteignable à la télécommande. */
    private fun focusFilter() {
        if (!isTouch) findViewById<View>(grid.nextFocusUpId)?.requestFocus()
    }

    /** Le focus reste sur la rangée, pour passer au filtre suivant. Retour ramène au menu, comme pour un onglet. */
    private fun choose(key: String) {
        // Ceux de l'écran affiché : la rangée peut dater d'un écran précédent.
        val filter = screen?.filters?.invoke()?.find { it.key == key } ?: return
        back.clear()
        show(filter.target(), keepFocus = true)
    }

    private fun show(target: Screen, keepFocus: Boolean = false) {
        screen = target
        next = null
        loading = true
        val request = ++generation
        title.text = target.title
        searchBar.visibility = if (target.isSearch) View.VISIBLE else View.GONE
        if (isTouch && !target.isSearch) {
            // Au toucher, le focus ne passe pas à autre chose en quittant la recherche.
            hideSuggestions()
            hideKeyboard()
        }
        playlists.visibility = if (target.channel == null) View.GONE else View.VISIBLE
        showFilters(target)
        adapter.replace(emptyList())
        fitColumns()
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
                    if (!keepFocus && !target.isSearch) focusFilter()
                } else {
                    grid.setSelection(0)
                    if (!keepFocus) grid.requestFocus()
                }
            }.onFailure {
                showMessage(getString(R.string.error, it.message ?: it.javaClass.simpleName))
                if (!keepFocus && !target.isSearch) focusFilter()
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

    private fun select(position: Int) {
        val item = Details.of(adapter.getItem(position))
        when {
            item.isChannel -> open(channel(item))
            item.isPlaylist -> open(playlist(item))
            else -> PlayerActivity.start(this, item, following(item))
        }
    }

    private fun following(item: Item): List<Item> =
        if (screen?.isQueue == true) adapter.after(item).filter { it.title != Details.UNAVAILABLE } else emptyList()

    private fun showMenu(card: Item) {
        val item = Details.of(card)
        val actions = ArrayList<Pair<Int, () -> Unit>>()
        if (item.isVideo) {
            actions += R.string.menu_play to {
                Store.clearProgress(item.url)
                PlayerActivity.start(this, item, following(item))
            }
            actions += (if (Store.isFavorite(item.url)) R.string.menu_not_favorite else R.string.menu_favorite) to {
                Store.toggleFavorite(item)
                refreshLocal()
                // Le cœur de la carte, dans toutes les listes.
                adapter.notifyDataSetChanged()
            }
            actions += (if (Store.isLater(item.url)) R.string.menu_not_later else R.string.menu_later) to {
                Store.toggleLater(item)
                refreshLocal()
            }
            screen?.playlist?.let { list ->
                actions += R.string.menu_not_in_playlist to {
                    Store.removeFromPlaylist(list, item)
                    refreshLocal()
                }
            }
        }
        if (item.isImported) actions += R.string.menu_delete_playlist to { confirmDelete(item) }
        if (item.authorUrl.isNotEmpty()) {
            val target = if (item.isChannel) item else Item.channel(item.authorUrl, item.author, item.thumb)
            val followed = Store.isFollowed(target.url)
            actions += R.string.menu_channel to { open(channel(target)) }
            actions += (if (followed) R.string.menu_unfollow else R.string.menu_follow) to {
                Store.toggleFollow(target)
                refreshLocal()
            }
        }
        if (screen?.title == getString(R.string.tab_history)) {
            actions += R.string.menu_forget to {
                Store.removeFromHistory(item)
                WatchNext.sync(this)
                refreshLocal()
            }
            actions += R.string.menu_clear to {
                Store.clearHistory()
                WatchNext.sync(this)
                refreshLocal()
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

    private fun confirmDelete(playlist: Item) {
        AlertDialog.Builder(this)
            .setTitle(playlist.title)
            .setMessage(R.string.playlist_delete_help)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ ->
                Store.deletePlaylist(playlist.title)
                refreshLocal()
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

        fun after(item: Item): List<Item> = items.drop(items.indexOfFirst { it.url == item.url } + 1).filter { it.isVideo }

        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = position.toLong()

        /** Une chaîne tient sur une ligne, sauf à côté de vidéos : les cartes d'une rangée ont la même hauteur. */
        override fun getItemViewType(position: Int) = when {
            isTouch && columns == 1 && items[position].isChannel -> 1
            isShorts -> 2
            else -> 0
        }

        override fun getViewTypeCount() = 3

        private fun inflate(layout: Int, parent: ViewGroup): View {
            val view = LayoutInflater.from(parent.context).inflate(layout, parent, false)
            if (!isShorts) return view
            val frame = view.findViewById<View>(R.id.thumb).parent as View
            if (frame is WideFrame) frame.isTall = true else frame.layoutParams.height = dp(212)
            return view
        }

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val layout = when {
                !isTouch -> R.layout.item_card
                getItemViewType(position) == 1 -> R.layout.item_channel_touch
                else -> R.layout.item_card_touch
            }
            val view = convertView ?: inflate(layout, parent)
            val item = items[position]
            bindCard(view, item, withSummary = screen?.hasSummaries == true)
            view.findViewById<View>(R.id.more)?.apply {
                visibility = if (item.authorUrl.isEmpty() && !item.isVideo && !item.isImported) View.GONE else View.VISIBLE
                setOnClickListener { showMenu(item) }
            }
            return view
        }
    }

    private companion object {
        const val VOICE = 1

        /** Le filtre « Toutes » de « Mes chaînes ». */
        const val ALL_CHANNELS = "channels"

        /** Le filtre « Top 100 » de « Musique ». */
        const val TOP_MUSIC = "top"

        /** Le filtre « Mes chaînes » de « Nouveautés ». */
        const val FOLLOWS = "follows"

        /** Le filtre « Tout » de la recherche. */
        const val NO_FILTER = "all"
        const val MAX_SUGGESTIONS = 8
    }
}
