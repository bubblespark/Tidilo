package me.bubblespark.tidilo.ui.screens.library

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CollectionDrillDownLightTest {
    @Test fun aLoadedCollectionLightsWithItsAccent() {
        assertEquals(Color.Red, collectionDrillDownLight(Color.Red, loading = false))
        assertEquals(Color.Red, collectionDrillDownLight(Color.Red, loading = true))
    }

    @Test fun rowsReloadingKeepTheShownLight() {
        // Unspecified tells AmbientLightingEffect to leave the kept request in place.
        assertEquals(Color.Unspecified, collectionDrillDownLight(null, loading = true))
    }

    @Test fun aCollectionMissingAfterLoadingClearsTheLight() {
        assertNull(collectionDrillDownLight(null, loading = false))
    }
}
