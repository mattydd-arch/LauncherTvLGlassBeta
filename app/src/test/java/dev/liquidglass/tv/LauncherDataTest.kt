package dev.liquidglass.tv
import org.junit.Assert.*
import org.junit.Test
class LauncherDataTest {
    private fun app(id: String, label: String) = TvApp(id, label, null, false)
    @Test fun favoritesLeadAndRespectOrder() {
        val apps=listOf(app("a","Alpha"),app("b","Beta"),app("c","Charlie"))
        assertEquals(listOf("c","a","b"),orderApps(apps,listOf("c","a")).map { it.packageName })
    }
    @Test fun missingFavoritesDoNotHideInstalledApps() {
        assertEquals(listOf("a","b"),orderApps(listOf(app("b","Beta"),app("a","Alpha")),listOf("missing")).map { it.packageName })
    }
    @Test fun movingLeftChangesOnlyFavoriteOrder() {
        assertEquals(listOf("b","a","c"),moveFavorite(listOf("a","b","c"),"b",-1))
    }
    @Test fun boundariesAreStable() {
        assertEquals(listOf("a","b"),moveFavorite(listOf("a","b"),"a",-1))
        assertEquals(listOf("a","b"),moveFavorite(listOf("a","b"),"b",1))
        assertEquals(emptyList<String>(),moveFavorite(emptyList(),"a",1))
    }
    @Test fun unknownPackageIsUnchanged() {
        assertEquals(listOf("a","b"),moveFavorite(listOf("a","b"),"missing",1))
    }
    @Test fun movingRightWorks() {
        assertEquals(listOf("b","a","c"),moveFavorite(listOf("a","b","c"),"a",1))
    }
}
