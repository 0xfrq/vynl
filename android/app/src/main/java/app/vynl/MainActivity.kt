package app.vynl

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.widget.TextView

class MainActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setContentView(TextView(this).apply {
            text = Core.tr("app-name")
            gravity = Gravity.CENTER
            textSize = 32f
        })
    }
}
