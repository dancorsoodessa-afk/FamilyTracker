package ru.moyasemya.familytracker

import android.inputmethodservice.InputMethodService
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.view.KeyEvent
import android.widget.Button
import android.widget.LinearLayout

class FamilyKeyboardService : InputMethodService() {
    private var upperCase = false
    private var symbols = false
    private var language = "ru"
    private var root: LinearLayout? = null

    override fun onCreateInputView(): View = buildKeyboard().also { root = it }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        updateLanguageFromSubtype()
        refreshKeyboard()
    }

    private fun buildKeyboard(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(dp(4), dp(5), dp(4), dp(5))
        setBackgroundColor(0xFFE6E8EB.toInt())
        root = this
        refreshKeyboard()
    }

    private fun updateLanguageFromSubtype() {
        val locale = runCatching { getSystemService(InputMethodManager::class.java).currentInputMethodSubtype?.locale }.getOrNull() ?: "ru_RU"
        language = when {
            locale.startsWith("uk", ignoreCase = true) -> "uk"
            locale.startsWith("en", ignoreCase = true) -> "en"
            else -> "ru"
        }
    }

    private fun languageLabel(): String = when (language) {
        "uk" -> "UK"
        "en" -> "EN"
        else -> "RU"
    }

    private fun switchLanguage() {
        if (switchToNextInputMethod(true)) {
            root?.postDelayed({
                updateLanguageFromSubtype()
                upperCase = false
                symbols = false
                refreshKeyboard()
            }, 120)
        }
    }

    private fun refreshKeyboard() {
        val layout = root ?: return
        layout.removeAllViews()
        val keyboardSize = getSharedPreferences("family_preferences", MODE_PRIVATE)
            .getInt("keyboard_size", 2).coerceIn(1, 3)
        val keyTextSize = when (keyboardSize) {
            1 -> 22f
            2 -> 27f
            else -> 32f
        }
        val keyHeightDp = when (keyboardSize) {
            1 -> 52
            2 -> 58
            else -> 64
        }
        val rows = when {
            symbols -> listOf(
                listOf("1","2","3","4","5","6","7","8","9","0"),
                listOf("@","#","₽","%","&","-","+","(",")","/"),
                listOf("=","*","«","»",":",";","!","?","⌫"),
                listOf("АБВ",languageLabel(),"ПРОБЕЛ",".","↵")
            )
            language == "en" && upperCase -> listOf(
                listOf("Q","W","E","R","T","Y","U","I","O","P"),
                listOf("A","S","D","F","G","H","J","K","L"),
                listOf("⇧","Z","X","C","V","B","N","M","⌫"),
                listOf("123",languageLabel(),"ПРОБЕЛ",".","↵")
            )
            language == "en" -> listOf(
                listOf("q","w","e","r","t","y","u","i","o","p"),
                listOf("a","s","d","f","g","h","j","k","l"),
                listOf("⇧","z","x","c","v","b","n","m","⌫"),
                listOf("123",languageLabel(),"ПРОБЕЛ",".","↵")
            )
            language == "uk" && upperCase -> listOf(
                listOf("Й","Ц","У","К","Е","Н","Г","Ш","Щ","З","Х"),
                listOf("Ф","І","В","А","П","Р","О","Л","Д","Ж","Є"),
                listOf("⇧","Я","Ч","С","М","И","Т","Ь","Б","Ю","⌫"),
                listOf("123","Ї","Ґ",languageLabel(),"ПРОБЕЛ",".","↵")
            )
            language == "uk" -> listOf(
                listOf("й","ц","у","к","е","н","г","ш","щ","з","х"),
                listOf("ф","і","в","а","п","р","о","л","д","ж","є"),
                listOf("⇧","я","ч","с","м","и","т","ь","б","ю","⌫"),
                listOf("123","ї","ґ",languageLabel(),"ПРОБЕЛ",".","↵")
            )
            upperCase -> listOf(
                listOf("Й","Ц","У","К","Е","Н","Г","Ш","Щ","З","Х"),
                listOf("Ф","Ы","В","А","П","Р","О","Л","Д","Ж","Э"),
                listOf("⇧","Я","Ч","С","М","И","Т","Ь","Б","Ю","⌫"),
                listOf("123","Ё",languageLabel(),"ПРОБЕЛ",".","↵")
            )
            else -> listOf(
                listOf("й","ц","у","к","е","н","г","ш","щ","з","х"),
                listOf("ф","ы","в","а","п","р","о","л","д","ж","э"),
                listOf("⇧","я","ч","с","м","и","т","ь","б","ю","⌫"),
                listOf("123","ё",languageLabel(),"ПРОБЕЛ",".","↵")
            )
        }
        rows.forEachIndexed { index, row ->
            val line = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            row.forEach { key ->
                val button = Button(this).apply {
                    text = key
                    textSize = if (key == "ПРОБЕЛ") (keyTextSize - 9f).coerceAtLeast(14f) else keyTextSize
                    setTypeface(typeface, Typeface.BOLD)
                    isAllCaps = false
                    minWidth = 0
                    minimumWidth = 0
                    minHeight = 0
                    minimumHeight = 0
                    setPadding(dp(1), 0, dp(1), 0)
                    setTextColor(0xFF17212B.toInt())
                    setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                        if (key in listOf("⌫","↵","123","АБВ","RU","UK","EN","⇧")) 0xFFB8C5D0.toInt() else 0xFFFFFFFF.toInt()
                    ))
                    setOnClickListener { handleKey(key) }
                }
                val weight = when (key) {
                    "ПРОБЕЛ" -> 2.5f
                    "RU", "UK", "EN" -> 1.1f
                    "⇧", "⌫", "↵", "123", "АБВ" -> 1.1f
                    else -> 1f
                }
                line.addView(button, LinearLayout.LayoutParams(0, dp(keyHeightDp), weight).apply {
                    setMargins(dp(2), dp(2), dp(2), dp(2))
                })
            }
            layout.addView(line, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }
    }

    private fun handleKey(key: String) {
        val input = currentInputConnection ?: return
        when (key) {
            "⌫" -> {
                if (!input.deleteSurroundingText(1, 0)) {
                    input.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL))
                    input.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL))
                }
            }
            "↵" -> {
                input.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
                input.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
            }
            "ПРОБЕЛ" -> input.commitText(" ", 1)
            "123" -> { symbols = true; refreshKeyboard() }
            "АБВ" -> { symbols = false; refreshKeyboard() }
            "⇧" -> { upperCase = !upperCase; refreshKeyboard() }
            "RU", "UK", "EN" -> switchLanguage()
            else -> input.commitText(key, 1)
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
