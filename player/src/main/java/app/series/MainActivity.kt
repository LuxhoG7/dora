package app.series

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import app.series.core.*
import kotlinx.coroutines.*

object Session { var playlist: PlaylistManager? = null }

fun Context.prefs() = getSharedPreferences("series", Context.MODE_PRIVATE)

fun border() = StateListDrawable().apply {
    fun box(c: Int) = GradientDrawable().apply { setColor(0x66000000); setStroke(6, c); cornerRadius = 8f }
    addState(intArrayOf(android.R.attr.state_focused), box(Color.YELLOW))
    addState(intArrayOf(), box(Color.TRANSPARENT))
}

fun Context.button(label: String, action: () -> Unit) = Button(this).apply {
    text = label; background = border(); setTextColor(Color.WHITE); setPadding(32, 16, 32, 16)
    setOnClickListener { action() }
}

class MainActivity : ComponentActivity() {
    private lateinit var list: ListView
    private lateinit var input: EditText

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        input = EditText(this).apply { hint = "Pega el link de la serie"; setSingleLine() }
        list = ListView(this).apply {
            setSelector(android.R.drawable.list_selector_background); isDrawSelectorOnTop = true
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; fitsSystemWindows = true; setPadding(48, 32, 48, 32)
            addView(input)
            addView(button("Cargar") { load(input.text.toString().trim()) })
            addView(button("Historial") { history() })
            addView(list)
        })
        history()
    }

    private fun saved() = prefs().getString("history", "")!!.split("\n").filter { it.isNotBlank() }

    private fun show(items: List<String>, click: (Int) -> Unit) {
        list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, items)
        list.setOnItemClickListener { _, _, i, _ -> click(i) }
    }

    private fun history() { val h = saved(); show(h) { load(h[it]) } }

    private fun load(url: String) {
        if (!url.startsWith("http")) return
        Toast.makeText(this, "Cargando…", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            try {
                val serie = withContext(Dispatchers.IO) { CatalogLoader.load(url) }
                val h = (listOf(url) + saved()).distinct().take(20)
                prefs().edit().putString("history", h.joinToString("\n")).apply()
                show(serie.episodios.map { it.titulo }) {
                    Session.playlist = PlaylistManager(serie, it)
                    startActivity(Intent(this@MainActivity, PlayerActivity::class.java))
                }
                list.setSelection(prefs().getInt("last:$url", 0)); list.requestFocus()
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                Toast.makeText(this@MainActivity, "Error: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }
}
