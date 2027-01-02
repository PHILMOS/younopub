package fr.younopub.tv

import android.animation.ValueAnimator
import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.view.ViewTreeObserver
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Menu à gauche de l'écran : une colonne d'icônes, qui s'élargit pour montrer les noms quand elle a le focus. */
class SideMenu(context: Context, attrs: AttributeSet?) : ScrollView(context, attrs) {
    private val closedWidth = resources.getDimensionPixelSize(R.dimen.menu_closed)
    private val openWidth = resources.getDimensionPixelSize(R.dimen.menu_open)
    private val items = LinearLayout(context)
    private var isOpen = false
    private var animator: ValueAnimator? = null

    /** L'entrée de l'écran affiché : c'est sur elle qu'on arrive en ouvrant le menu. */
    private var selected: View? = null

    /** Sur un téléphone, le menu est toujours large : [TouchMenu] le montre et le cache. */
    private val isTouch = context.isTouch

    /** Une entrée vient d'être touchée. */
    var onChoice = {}
    var onSelect: (View) -> Unit = {}

    private val onFocus = ViewTreeObserver.OnGlobalFocusChangeListener { _, new ->
        if (new != null && !isTouch) setOpen(new.parent === items)
    }

    init {
        isFocusable = false
        isVerticalScrollBarEnabled = false
        isFillViewport = true
        items.orientation = LinearLayout.VERTICAL
        // Largeur fixe : fermé, le menu coupe les noms sans déplacer les icônes.
        addView(items, LayoutParams(openWidth, LayoutParams.WRAP_CONTENT))
    }

    fun add(icon: Int, label: Int?, action: () -> Unit): TextView {
        val item = inflate(R.layout.item_menu)
        item.id = generateViewId()
        item.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0)
        if (label != null) item.setText(label)
        item.setOnClickListener {
            onChoice()
            action()
        }
        items.addView(item)
        return item
    }

    /** Pousse la suite en bas de l'écran. */
    fun addSpace() = items.addView(View(context), LinearLayout.LayoutParams(0, 0, 1f))

    fun select(item: View) {
        selected?.isActivated = false
        selected = item
        item.isActivated = true
        onSelect(item)
    }

    val selectedId get() = selected?.id ?: NO_ID

    fun focus() {
        selected?.requestFocus()
    }

    val isFocusInside get() = items.hasFocus()

    /**
     * Depuis l'extérieur, les flèches ne mènent qu'à l'entrée choisie, pas à la plus proche. Et seulement vers la
     * gauche : même fermé, les entrées s'étendent sous le contenu, et « haut » s'y arrêterait avant la recherche.
     */
    override fun addFocusables(views: ArrayList<View>, direction: Int, focusableMode: Int) {
        val target = selected
        when {
            target == null || items.hasFocus() -> super.addFocusables(views, direction, focusableMode)
            direction != FOCUS_UP && direction != FOCUS_DOWN && direction != FOCUS_RIGHT -> views.add(target)
        }
    }

    /** Où mène « droite » quand Android ne trouve rien. */
    var exit: View? = null

    override fun focusSearch(focused: View?, direction: Int): View? =
        super.focusSearch(focused, direction) ?: exit?.takeIf { direction == FOCUS_RIGHT && it.isShown }

    private fun inflate(layout: Int) =
        LayoutInflater.from(context).inflate(layout, items, false) as TextView

    private fun setOpen(open: Boolean) {
        if (open == isOpen) return
        isOpen = open
        animator?.cancel()
        animator = ValueAnimator.ofInt(width, if (open) openWidth else closedWidth).apply {
            duration = 150
            addUpdateListener {
                layoutParams = layoutParams.apply { width = it.animatedValue as Int }
            }
            start()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnGlobalFocusChangeListener(onFocus)
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnGlobalFocusChangeListener(onFocus)
        super.onDetachedFromWindow()
    }
}
