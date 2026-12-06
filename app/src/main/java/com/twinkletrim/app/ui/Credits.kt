package com.twinkletrim.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mikepenz.aboutlibraries.ui.compose.m3.LibrariesContainer
import com.mikepenz.aboutlibraries.ui.compose.android.produceLibraries
import com.twinkletrim.app.R

/** Data credits each source's licence requires, then every bundled open-source library and its licence. */
private val DataCredits = listOf(
    Triple("Map data © OpenStreetMap contributors (ODbL 1.0)", "OpenStreetMap", "https://www.openstreetmap.org/copyright"),
    Triple("Building data © Overture Maps Foundation (ODbL / CDLA-Permissive-2.0), incl. OpenStreetMap, Esri Community Maps (CC BY 4.0), Microsoft (ODbL), Google Open Buildings (CC BY 4.0), USGS", "Overture Maps", "https://docs.overturemaps.org/attribution/"),
    Triple("Imagery: Powered by Esri. Source: Esri, Vantor, Earthstar Geographics, and the GIS User Community. Labels: Esri, HERE, Garmin, © OpenStreetMap contributors", "Esri", "https://www.esri.com/en-us/legal/terms/data-attributions"),
    Triple("Street photos © Mapillary contributors and © KartaView contributors, CC BY-SA 4.0 (cropped)", "Mapillary / KartaView", "https://www.mapillary.com"),
    Triple("This product uses the US Census Bureau Geocoder API but is not endorsed or certified by the Census Bureau", "US Census", "https://geocoding.geo.census.gov"),
    Triple("Google Maps Platform content is subject to Google's terms", "Google Maps", "https://maps.google.com/help/terms_maps/"),
    Triple("OkHttp bundles the Public Suffix List, Mozilla Public License 2.0", "Public Suffix List", "https://publicsuffix.org"),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreditsSheet(onDismiss: () -> Unit) {
    val uri = LocalUriHandler.current
    val libraries by produceLibraries(R.raw.aboutlibraries)
    ModalBottomSheet(onDismiss, containerColor = Brand.Sheet, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.92f).navigationBarsPadding()) {
            Column(Modifier.padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Licences & credits", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                DataCredits.forEach { (text, name, url) ->
                    Row(Modifier.clickable { uri.openUri(url) }, verticalAlignment = Alignment.Top) {
                        Text(name, color = Gold, fontSize = 12.sp, modifier = Modifier.width(118.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(text, color = Color.White.copy(alpha = 0.7f), fontSize = 11.sp)
                    }
                }
                Text("Open-source software", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 8.dp))
            }
            LibrariesContainer(libraries, Modifier.fillMaxWidth().weight(1f))
        }
    }
}
