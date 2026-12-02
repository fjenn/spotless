// Search › Browse's Charts and New releases pages (Spotify iOS has both as Browse tiles; the
// desktop's routes/charts and routes/new-releases): a coloured header, then the core's shelves.
package app.spotless.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.spotless.app.LocalAppModel
import app.spotless.components.Icon
import app.spotless.components.SectionTitle
import app.spotless.core.BrowseItem
import app.spotless.core.ChartSection
import app.spotless.core.ChartsPage
import app.spotless.core.NewReleasesPage
import app.spotless.design.ArtImage
import app.spotless.design.stroke
import app.spotless.design.Button
import app.spotless.design.Capsule
import app.spotless.design.Color
import app.spotless.design.ForegroundStyle
import app.spotless.design.Menu
import app.spotless.design.Metrics
import app.spotless.design.Oklab
import app.spotless.design.Palette
import app.spotless.design.PlainButtonStyle
import app.spotless.design.ScrollView
import app.spotless.design.Space
import app.spotless.design.Text
import app.spotless.design.Typo
import app.spotless.design.opacity
import app.spotless.shell.chromeInset
import kotlinx.coroutines.CancellationException

/** The big title both pages open with, over their colour wash (the desktop's `BrowseHeader`). */
@Composable
private fun BrowseHeader(title: String, trailing: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.gutter).padding(top = 72.dp).padding(bottom = Space.l), verticalArrangement = Arrangement.spacedBy(Space.m)) {
        Text(title, font = Typo.font(36, Typo.Weight.extraBold), color = Color.White)
        trailing()
    }
}

/**
 * `.browseWash(color)` and the page around it: the header's colour washing down from under the
 * status bar to the page background, the scrolled content, and the back button over it.
 */
@Composable
private fun BrowsePage(wash: String, tag: String, content: @Composable () -> Unit) {
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    ForegroundStyle(Palette.text) {
        Box(Modifier.testTag(tag).fillMaxSize().background(Palette.base)) {
            // `.frame(height: 340).ignoresSafeArea(edges: .top)`: the fixed frame moves up to the screen's top; it does not grow.
            Box(Modifier.fillMaxWidth().height(340.dp).background(Brush.verticalGradient(Oklab.gradient(listOf(Color(hex = wash), Palette.base)))))
            ScrollView(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxWidth().statusBarsPadding().chromeInset().padding(bottom = Space.xxl), verticalArrangement = Arrangement.spacedBy(Space.xl)) { content() }
            }
            BackButton(Modifier.statusBarsPadding().padding(start = Space.s + 2.dp).padding(top = 4.dp))
        }
    }
}

@Composable
private fun Shelf(title: String, items: List<BrowseItem>) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.m)) {
        SectionTitle(title = title)
        CardShelf(items = items)
    }
}

@Composable
fun ChartsView() {
    val app = LocalAppModel.current
    var page by remember { mutableStateOf<ChartsPage?>(null) }
    var failed by remember { mutableStateOf(false) }
    var country by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }

    BrowsePage("#8d67ab", "charts-page") {
        BrowseHeader(title = "Charts") {
            // The chart's country (Global, or one of YouTube's): remembered by the core once picked.
            val p = page
            if (p != null && p.countries.isNotEmpty()) {
                Menu(Modifier.testTag("charts-country"), content = {
                    for (c in p.countries) Button(c.name, checked = c.code == p.country?.code) { country = c.code }
                }) {
                    Row(Modifier.height(32.dp).stroke(1.dp, Color.White.opacity(0.7), Capsule).padding(horizontal = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(Space.xs), verticalAlignment = Alignment.CenterVertically) {
                        Text(p.country?.name ?: "Global", font = Typo.font(14, Typo.Weight.bold), color = Color.White)
                        Icon("caret-down", size = 14.dp, tint = Color.White)
                    }
                }
            }
        }
        val p = page
        if (p != null) {
            if (p.featured.isNotEmpty()) Shelf("Featured charts", p.featured)
            for (s in p.sections) {
                if (s.kind == "top_artists") Ranked(s) else Shelf(s.title, s.items.map { it.item })
            }
        } else {
            EntityLoadState(failed = failed) { failed = false; attempt += 1 }
        }
    }
    LaunchedEffect(country, attempt) {
        try { page = app.core.getCharts(country = country) } catch (e: CancellationException) { throw e } catch (_: Exception) { if (page == null) failed = true }
    }
}

/** Top artists: a numbered list with each artist's movement, the first 10 (Spotify's chart rows). */
@Composable
private fun Ranked(s: ChartSection) {
    val app = LocalAppModel.current
    Column {
        SectionTitle(title = s.title, modifier = Modifier.padding(bottom = Space.s))
        for ((i, e) in s.items.take(10).withIndex()) {
            Button({ app.router.open(e.item) }, Modifier.testTag("chart-artist"), style = PlainButtonStyle) {
                Row(Modifier.fillMaxWidth().height(Metrics.rowHeight).padding(horizontal = Space.gutter),
                    horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
                    Text("${e.rank ?: (i + 1)}", Modifier.width(24.dp), font = Typo.font(16).monospacedDigit(), color = Palette.subdued, textAlign = TextAlign.End)
                    Box(Modifier.width(16.dp), contentAlignment = Alignment.Center) { Trend(e.trend) }
                    ArtImage(e.item.thumbnail, Modifier.size(Metrics.rowArt), px = 144, circle = true)
                    Column(Modifier.weight(1f).padding(end = Space.m), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(e.item.title, font = Typo.rowTitle, lineLimit = 1)
                        e.item.subtitle?.let { sub -> Text(sub, font = Typo.rowSubtitle, color = Palette.subdued, lineLimit = 1) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Trend(t: String?) {
    when (t) {
        "up" -> Icon("caret-down", Modifier.graphicsLayer { rotationZ = 180f }.semantics { contentDescription = "Up" }, fill = true, size = 14.dp, tint = Palette.positive)
        "down" -> Icon("caret-down", Modifier.semantics { contentDescription = "Down" }, fill = true, size = 14.dp, tint = Color(hex = "#f3727f"))
        "new" -> Text("NEW", font = Typo.font(9, Typo.Weight.bold), color = Palette.accentText, lineLimit = 1)
        else -> Box(Modifier.size(width = 8.dp, height = 2.dp).background(Palette.subdued, Capsule).semantics { contentDescription = "No change" })
    }
}

@Composable
fun NewReleasesView() {
    val app = LocalAppModel.current
    var page by remember { mutableStateOf<NewReleasesPage?>(null) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }

    BrowsePage("#e8115b", "new-releases-page") {
        BrowseHeader(title = "New Releases") {}
        val p = page
        if (p != null) {
            p.mix?.let { mix -> Shelf("Made for new music", listOf(mix)) }
            for (s in p.sections) Shelf(s.title, s.items)
        } else {
            EntityLoadState(failed = failed) { failed = false; attempt += 1 }
        }
    }
    LaunchedEffect(attempt) {
        try { page = app.core.getNewReleases() } catch (e: CancellationException) { throw e } catch (_: Exception) { if (page == null) failed = true }
    }
}
