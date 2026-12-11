package com.meteocool.app.settings

import com.meteocool.app.resources.Res
import com.meteocool.app.resources.settings_source_blitzortung
import com.meteocool.app.resources.settings_source_chmi
import com.meteocool.app.resources.settings_source_dhmz
import com.meteocool.app.resources.settings_source_dmi
import com.meteocool.app.resources.settings_source_dwd
import com.meteocool.app.resources.settings_source_environment_canada
import com.meteocool.app.resources.settings_source_eumetnet
import com.meteocool.app.resources.settings_source_fmi
import com.meteocool.app.resources.settings_source_imgw
import com.meteocool.app.resources.settings_source_kaur
import com.meteocool.app.resources.settings_source_knmi
import com.meteocool.app.resources.settings_source_lhmt
import com.meteocool.app.resources.settings_source_met_eireann
import com.meteocool.app.resources.settings_source_met_norway
import com.meteocool.app.resources.settings_source_meteofrance
import com.meteocool.app.resources.settings_source_meteoswiss
import com.meteocool.app.resources.settings_source_noaa
import com.meteocool.app.resources.settings_source_osm
import com.meteocool.app.resources.settings_source_protomaps
import com.meteocool.app.resources.settings_source_rmi
import com.meteocool.app.resources.settings_source_shmu
import com.meteocool.app.resources.settings_source_smhi
import com.meteocool.app.resources.settings_source_vmm
import org.jetbrains.compose.resources.StringResource

/** A data provider: its attribution as the provider asks for it, what we use, and its licence page. */
class DataSource(val name: String, val detail: StringResource, val url: String)

/** Software or material in the app (THIRD_PARTY.md), with its licence. */
class Licence(val name: String, val licence: String, val url: String)

/** Where the meteocool backend's data comes from; the Android app's list, minus what this app doesn't show. */
val DATA_SOURCES = listOf(
    DataSource("© Deutscher Wetterdienst (DWD)", Res.string.settings_source_dwd, "https://www.dwd.de/EN/service/copyright/copyright_node.html"),
    DataSource("© MeteoSwiss", Res.string.settings_source_meteoswiss, "https://opendatadocs.meteoswiss.ch/general/terms-of-use"),
    DataSource("© Météo-France", Res.string.settings_source_meteofrance, "https://www.etalab.gouv.fr/licence-ouverte-open-licence/"),
    DataSource("© Český hydrometeorologický ústav (ČHMÚ)", Res.string.settings_source_chmi, "https://www.chmi.cz/o-chmu/caste-dotazy-faq/open-data"),
    DataSource("© IMGW-PIB", Res.string.settings_source_imgw, "https://danepubliczne.imgw.pl/regulations"),
    DataSource("© RMI", Res.string.settings_source_rmi, "https://opendata.meteo.be/termsandconditions"),
    DataSource("© VMM", Res.string.settings_source_vmm, "https://creativecommons.org/licenses/by/4.0/"),
    DataSource("© SHMÚ", Res.string.settings_source_shmu, "https://opendata.shmu.sk/README.txt"),
    DataSource("© LHMT", Res.string.settings_source_lhmt, "https://api.meteo.lt/"),
    DataSource("© Keskkonnaagentuur", Res.string.settings_source_kaur, "https://keskkonnaportaal.ee/et/avaandmed/meteoroloogiliste-radarite-andmestik"),
    DataSource("© Met Éireann", Res.string.settings_source_met_eireann, "https://www.met.ie/about-us/specialised-services/open-data"),
    DataSource("© DHMZ", Res.string.settings_source_dhmz, "https://klima.hr/razno/katalog_i_cjenikDHMZ.pdf"),
    DataSource("© DMI", Res.string.settings_source_dmi, "https://www.dmi.dk/friedata/dokumentation/terms-of-use"),
    DataSource("© KNMI", Res.string.settings_source_knmi, "https://creativecommons.org/licenses/by/4.0/"),
    DataSource("© FMI", Res.string.settings_source_fmi, "https://en.ilmatieteenlaitos.fi/open-data-licence"),
    DataSource("© SMHI", Res.string.settings_source_smhi, "https://www.smhi.se/data/om-smhis-data/villkor-for-anvandning"),
    DataSource("© MET Norway", Res.string.settings_source_met_norway, "https://www.met.no/en/free-meteorological-data/Licensing-and-crediting"),
    DataSource("EUMETNET Open Radar Data", Res.string.settings_source_eumetnet, "https://eumetnet.github.io/openradardata-documentation/"),
    DataSource("NOAA/NWS, NOAA/NSSL MRMS", Res.string.settings_source_noaa, "https://www.weather.gov/disclaimer"),
    DataSource("Environment Canada", Res.string.settings_source_environment_canada, "https://www.canada.ca/en/environment-climate-change.html"),
    DataSource("© Blitzortung.org", Res.string.settings_source_blitzortung, "https://www.blitzortung.org/en/contact.php"),
    DataSource("© OpenStreetMap contributors", Res.string.settings_source_osm, "https://www.openstreetmap.org/copyright"),
    DataSource("© Protomaps", Res.string.settings_source_protomaps, "https://protomaps.com"),
)

private const val APACHE_2 = "https://www.apache.org/licenses/LICENSE-2.0"

/** Everything in THIRD_PARTY.md. Keep the two in step. */
val LICENCES = listOf(
    // The old app's wording, which it never translated either.
    Licence("App icon: Artwork designed by Freepik", "Freepik licence, attribution required", "https://www.freepik.com"),
    Licence("Noto Sans (map glyphs)", "SIL Open Font License 1.1", "https://openfontlicense.org/open-font-license-official-text/"),
    Licence("Material Symbols (icons)", "Apache 2.0", "https://github.com/google/material-design-icons"),
    Licence("MapLibre Native, maplibre-native-ffi", "BSD 2-Clause", "https://github.com/maplibre/maplibre-native/blob/main/LICENSE.md"),
    Licence("MapLibre Compose", "BSD 3-Clause", "https://github.com/maplibre/maplibre-compose/blob/main/LICENSE"),
    Licence("Protomaps basemaps (tile schema and map style)", "BSD 3-Clause", "https://github.com/protomaps/basemaps/blob/main/LICENSE.md"),
    Licence("Compose Multiplatform, AndroidX Core, Activity, Lifecycle, Glance and WorkManager", "Apache 2.0", APACHE_2),
    Licence("Kotlin, kotlinx.coroutines, kotlinx.serialization, kotlinx-io", "Apache 2.0", APACHE_2),
    Licence("Ktor client with the OkHttp and Darwin engines, OkHttp, Okio", "Apache 2.0", APACHE_2),
    Licence("Koin", "Apache 2.0", APACHE_2),
    Licence("Multiplatform Settings", "Apache 2.0", APACHE_2),
    Licence("OpenStreetMap data", "ODbL 1.0", "https://www.openstreetmap.org/copyright"),
)

const val APP_LICENCE_URL = "https://github.com/meteocool/mobile-native/blob/main/LICENSE"
const val GITHUB_URL = "https://github.com/meteocool/mobile-native"
const val FEEDBACK_URL = "mailto:support@meteocool.com"
const val ABOUT_URL = "https://meteocool.com"
const val PRIVACY_URL = "https://meteocool.com/privacy.html"
