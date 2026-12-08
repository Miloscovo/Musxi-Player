package tech.musxi.player.ui.pairing

import org.junit.Assert.assertEquals
import org.junit.Test

class ScannerCameraBindingTest {
    @Test fun providerReturningAfterPageExitDoesNotBind() {
        val owner = ScannerCameraBinding()
        owner.close()
        owner.bind { error("Exited scanner cannot acquire camera use cases") }
    }

    @Test fun lateOldProviderDoesNotInterfereWithTheNewScanner() {
        val old = ScannerCameraBinding()
        val current = ScannerCameraBinding()
        val events = mutableListOf<String>()
        old.close()
        current.bind {
            events.add("bind current")
            val release = { events.add("unbind current"); Unit }
            release
        }
        old.bind { error("Reentered scanner owns the camera") }
        old.close()
        assertEquals(listOf("bind current"), events)
        current.close()
        current.close()
        assertEquals(listOf("bind current", "unbind current"), events)
    }
}
