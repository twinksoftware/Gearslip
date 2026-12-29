package app.seb3thehacker.gearslip.wireless

import android.companion.CompanionDeviceService

/** Android calls this when a car approved in [WirelessAuto] connects over Bluetooth. */
class CarPresenceService : CompanionDeviceService() {

    /**
     * Android binds this while the car is here, and binds it again after Gearslip's process dies,
     * but tells it the car appeared only once: see [WirelessAuto.restartedMidDrive].
     */
    override fun onCreate() {
        super.onCreate()
        WirelessAuto.restartedMidDrive(applicationContext)
        app.seb3thehacker.gearslip.applecar.AppleCarLink.listenInBackground(applicationContext)
    }

    @Deprecated("Deprecated in Java")
    override fun onDeviceAppeared(address: String) {
        WirelessAuto.carAppeared(applicationContext, address)
    }

    @Deprecated("Deprecated in Java")
    override fun onDeviceDisappeared(address: String) {
        // Wireless boxes close their own Bluetooth a second after the session is up over Wi-Fi.
        // While the session runs, the car is still here: stopping the capture then cut the music
        // for the whole drive (#195). A car that really leaves ends the session, or CarAudio's
        // "no car" timer stops the capture.
        val phase = app.seb3thehacker.gearslip.SessionStatus.state.value.phase
        if (phase == app.seb3thehacker.gearslip.SessionStatus.Phase.CONNECTING ||
            phase == app.seb3thehacker.gearslip.SessionStatus.Phase.PROJECTING
        ) {
            app.seb3thehacker.gearslip.GearslipLog.i("audio: the car's Bluetooth went, but the session is still up - keeping the capture")
            return
        }
        // The car's Bluetooth went with it, so it isn't coming back in a moment: see CarAudio.carLeft.
        app.seb3thehacker.gearslip.audio.CarAudio.carLeft("the car's Bluetooth went")
    }
}
