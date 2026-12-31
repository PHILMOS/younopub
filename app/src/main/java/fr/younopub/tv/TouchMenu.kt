package fr.younopub.tv

import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView

/** Sur un téléphone : le menu est un tiroir, et ses entrées les plus utiles sont aussi en bas de l'écran. */
class TouchMenu(root: View, private val menu: SideMenu) {
    private val scrim = root.findViewById<View>(R.id.scrim)
    private val bar = root.findViewById<LinearLayout>(R.id.bottom_bar)
    private val shortcuts = HashMap<View, View>()

    var isOpen = false
        private set

    init {
        menu.visibility = View.INVISIBLE
        root.findViewById<View>(R.id.open_menu).setOnClickListener { open() }
        scrim.setOnClickListener { close() }
        menu.onChoice = ::close
        menu.onSelect = { item -> shortcuts.forEach { (target, view) -> view.isActivated = target === item } }
    }

    fun addShortcut(icon: Int, label: Int, target: View) {
        val view = TextView(bar.context, null, 0, R.style.Shortcut)
        view.setText(label)
        view.setCompoundDrawablesRelativeWithIntrinsicBounds(0, icon, 0, 0)
        view.setOnClickListener { target.performClick() }
        view.isActivated = target.isActivated
        bar.addView(view, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        shortcuts[target] = view
    }

    private fun open() {
        isOpen = true
        scrim.visibility = View.VISIBLE
        menu.visibility = View.VISIBLE
        menu.translationX = -menu.width.toFloat()
        menu.animate().translationX(0f).setDuration(200).setInterpolator(DecelerateInterpolator()).withEndAction(null)
    }

    fun close() {
        if (!isOpen) return
        isOpen = false
        scrim.visibility = View.GONE
        menu.animate().translationX(-menu.width.toFloat()).setDuration(150)
            .withEndAction { menu.visibility = View.INVISIBLE }
    }
}
