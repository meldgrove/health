package io.github.meldgrove.health

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import io.github.meldgrove.health.core.Mailbox

/** Takes the link and opens the app as its icon does, so that Android does not remember the link. */
class LinkActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mailbox = Mailbox.parse(intent.dataString.orEmpty())
        (application as HealthApp).offered = mailbox?.let(::Offer)
        if (mailbox == null) Toast.makeText(this, "This is not a link for the encrypted copy.", Toast.LENGTH_LONG).show()
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClass(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }
}
