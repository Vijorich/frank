package app.frank.healthconnect

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import app.frank.MainActivity
import app.frank.nav.AppDeepLinks

class HealthConnectRationaleActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppDeepLinks.submit(AppDeepLinks.Target.HealthConnect)
        startActivity(
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        finish()
    }
}
