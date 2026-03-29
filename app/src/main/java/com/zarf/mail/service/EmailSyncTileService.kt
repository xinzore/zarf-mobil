package com.zarf.mail.service

import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import androidx.annotation.RequiresApi
import com.zarf.mail.worker.EmailSyncWorker

@RequiresApi(Build.VERSION_CODES.N)
class EmailSyncTileService : TileService() {

    private val frameIcons = intArrayOf(
        com.zarf.mail.R.drawable.ic_sync_frame_0,
        com.zarf.mail.R.drawable.ic_sync_frame_1,
        com.zarf.mail.R.drawable.ic_sync_frame_2,
        com.zarf.mail.R.drawable.ic_sync_frame_3,
        com.zarf.mail.R.drawable.ic_sync_frame_4,
        com.zarf.mail.R.drawable.ic_sync_frame_5,
        com.zarf.mail.R.drawable.ic_sync_frame_6,
        com.zarf.mail.R.drawable.ic_sync_frame_7
    )
    private var frameIndex = 0
    private var isAnimating = false

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val frameRunnable = object : Runnable {
        override fun run() {
            if (!isAnimating) return
            val tile = qsTile ?: return
            tile.icon = android.graphics.drawable.Icon.createWithResource(
                this@EmailSyncTileService,
                frameIcons[frameIndex]
            )
            tile.updateTile()
            frameIndex = (frameIndex + 1) % frameIcons.size
            handler.postDelayed(this, 120)
        }
    }
    private val resetRunnable = Runnable {
        try {
            isAnimating = false
            handler.removeCallbacks(frameRunnable)
            val tile = qsTile ?: return@Runnable
            tile.state = Tile.STATE_INACTIVE
            tile.label = "Zarf Senkronizasyon"
            tile.icon = android.graphics.drawable.Icon.createWithResource(this, com.zarf.mail.R.drawable.ic_sync_24)
            tile.updateTile()
        } catch (_: Exception) { }
    }

    override fun onClick() {
        super.onClick()
        
        // Trigger one-time sync
        EmailSyncWorker.enqueueOneTimeSync(this)
        
        // Update tile state to active to show feedback
        qsTile.state = Tile.STATE_ACTIVE
        qsTile.label = "Senkronize ediliyor..."
        qsTile.updateTile()

        // Start frame animation fallback (works on launchers that ignore AnimatedVectorDrawable)
        isAnimating = true
        frameIndex = 0
        handler.removeCallbacks(frameRunnable)
        handler.post(frameRunnable)
        
        // Show feedback
        Toast.makeText(this, "E-postalar senkronize ediliyor...", Toast.LENGTH_SHORT).show()
        
        // Reset to inactive after 2 seconds
        handler.removeCallbacks(resetRunnable)
        handler.postDelayed(resetRunnable, 2000)
    }

    override fun onStartListening() {
        super.onStartListening()
        isAnimating = false
        handler.removeCallbacks(frameRunnable)
        // Default state
        qsTile.state = Tile.STATE_INACTIVE
        qsTile.label = "Zarf Senkronizasyon"
        qsTile.icon = android.graphics.drawable.Icon.createWithResource(this, com.zarf.mail.R.drawable.ic_sync_24)
        qsTile.updateTile()
    }

    override fun onStopListening() {
        super.onStopListening()
        isAnimating = false
        handler.removeCallbacks(frameRunnable)
        handler.removeCallbacks(resetRunnable)
    }
}
