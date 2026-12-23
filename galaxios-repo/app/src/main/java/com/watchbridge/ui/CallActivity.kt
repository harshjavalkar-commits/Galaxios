package com.watchbridge.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import com.watchbridge.MainActivity
import com.watchbridge.classic.Phonebook
import com.watchbridge.ui.screens.dial

/** Calls a number from the Favourites tile: tiles can only start activities. */
class CallActivity : Activity() {
    companion object {
        const val EXTRA_NUMBER = "number"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Other apps can start this too: only numbers from the recent calls, as on the tile
        val number = intent.getStringExtra(EXTRA_NUMBER)
            ?.takeIf { wanted -> Phonebook.get(this).calls.value.any { it.number == wanted } }
        when {
            number.isNullOrBlank() -> Unit
            checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED -> dial(this, number)
            else -> {
                // The permission is asked for on the Phone screen
                Toast.makeText(this, "Allow calls once: open Phone in Galaxios.", Toast.LENGTH_LONG).show()
                startActivity(Intent(this, MainActivity::class.java))
            }
        }
        finish()
    }
}
