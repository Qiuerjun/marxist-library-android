package app.marxistlibrary.reader.reader

import android.graphics.Rect
import android.view.ActionMode
import android.view.Menu
import android.view.View
import android.widget.PopupMenu

// WebView owns the selection and handles. Giving the callback a local ActionMode keeps
// the platform from creating a second floating window, even for the first frame.
internal class LibrarySelectionMode(
    private val host: View,
    private val callback: Callback2,
    private val display: (Rect?) -> Unit,
    private val openSystem: (Callback2) -> ActionMode?
) : ActionMode() {
    // Use a framework Menu and inflater for Chromium's actions. Never show this popup.
    private val actions = PopupMenu(host.context, host)
    private var system: ActionMode? = null
    private var finished = false
    private var started = false
    private var titleText: CharSequence? = null
    private var subtitleText: CharSequence? = null
    private var custom: View? = null
    private var hidden = false
    private val show = Runnable {
        hidden = false
        invalidateContentRect()
    }

    init { type = TYPE_FLOATING }

    fun start(): Boolean {
        if (!callback.onCreateActionMode(this, menu) || finished) return false
        started = true
        invalidate()
        return !finished
    }

    fun useSystem() {
        if (finished || system != null) return
        host.removeCallbacks(show)
        hidden = false
        display(null)
        // Chromium keeps the object returned by startActionMode for later handle
        // moves and dismissal. Forward those calls after switching toolbars.
        system = openSystem(callback)
        if (system == null) finish()
    }

    override fun invalidate() {
        if (!started || finished) return
        system?.let { it.invalidate(); return }
        callback.onPrepareActionMode(this, menu)
        invalidateContentRect()
    }

    override fun invalidateContentRect() {
        if (!started || finished || hidden) return
        system?.let { it.invalidateContentRect(); return }
        val bounds = Rect()
        callback.onGetContentRect(this, host, bounds)
        if (bounds.isEmpty) {
            useSystem()
            return
        }
        val origin = IntArray(2)
        host.getLocationInWindow(origin)
        bounds.offset(origin[0], origin[1])
        display(bounds)
    }

    override fun hide(duration: Long) {
        if (finished) return
        system?.let { it.hide(duration); return }
        host.removeCallbacks(show)
        // During a handle drag WebView keeps invalidating the bounds between hide()
        // calls. Keep them hidden until release instead of flashing at every position.
        if (duration == 0L) show.run() else {
            hidden = true
            display(null)
            host.postDelayed(show, if (duration < 0L) 200L else duration)
        }
    }

    fun dispose() {
        finished = true
        host.removeCallbacks(show)
    }

    override fun finish() {
        if (finished) return
        dispose()
        system?.let { it.finish(); return }
        callback.onDestroyActionMode(this)
    }

    override fun getMenu(): Menu = system?.menu ?: actions.menu
    override fun getMenuInflater() = system?.menuInflater ?: actions.menuInflater
    override fun getTitle() = titleText
    override fun setTitle(title: CharSequence?) { titleText = title }
    override fun setTitle(resId: Int) = setTitle(host.context.getText(resId))
    override fun getSubtitle() = subtitleText
    override fun setSubtitle(subtitle: CharSequence?) { subtitleText = subtitle }
    override fun setSubtitle(resId: Int) = setSubtitle(host.context.getText(resId))
    override fun getCustomView() = custom
    override fun setCustomView(view: View?) { custom = view }
}
