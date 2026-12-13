package com.rowforge

import android.app.Activity
import android.webkit.JavascriptInterface
import android.webkit.WebView
import org.json.JSONArray
import org.json.JSONObject

/** JS <-> native. The page calls Android.connect("pm5"|"pm3"); we push data back via RF.* */
class Bridge(private val a: Activity, private val web: WebView) {
    private var ble: Pm5Ble? = null
    private var usb: Pm3Usb? = null

    private fun js(code: String) { web.post { web.evaluateJavascript(code, null) } }
    fun data(o: JSONObject) = js("RF.data($o)")
    fun curve(c: List<Double>, len: Double) = js("RF.curve(${JSONArray(c)},$len)")
    fun msg(m: String) = js("RF.msg(${JSONObject.quote(m)})")

    @JavascriptInterface fun connect(kind: String) {
        disconnect()
        if (kind == "pm5") ble = Pm5Ble(a, this).also { it.start() }
        else usb = Pm3Usb(a, this).also { it.start() }
    }
    @JavascriptInterface fun disconnect() {
        ble?.stop(); usb?.stop(); ble = null; usb = null
    }
}
