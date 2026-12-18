package fr.luba.poc.map

import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every area can be renamed in the app whatever its source; when an area is remapped, the new one takes its name from the app. */
class AreaNamesTest {
    private val dir = Files.createTempDirectory("names").toFile()
    @After fun clear() { dir.deleteRecursively() }

    private fun square(x: Double, y: Double, s: Double = 6.0) = listOf(Point(x, y), Point(x + s, y), Point(x + s, y + s), Point(x, y + s))
    private val lawn = square(0.0, 0.0)
    private val shed = square(20.0, 0.0)

    @Test fun aRenamedRobotAreaShowsTheAppNameAndKeepsItAcrossReads() {
        AreaNames.load(dir)
        val map = RobotMap(listOf(MapShape(101L, 0, lawn, "area 1"), MapShape(102L, 0, shed, "Area B")), true, "BLE")
        AreaNames.observe(map, emptyList())
        assertSame("no app name yet: same map", map, AreaNames.over(map))
        assertTrue(AreaNames.rename(101L, "Area A", lawn))
        assertEquals("Area A", AreaNames.over(map).shapes.first { it.id == 101L }.name)
        assertEquals("Area B", AreaNames.over(map).shapes.first { it.id == 102L }.name)
        // A later read with the robot's name unchanged keeps the app name; reloaded from the file too.
        AreaNames.observe(map, emptyList())
        AreaNames.load(dir)
        assertEquals("Area A", AreaNames.appName(101L))
    }

    @Test fun aRemappedAreaTakesTheAppNameOfTheOneItReplaces() {
        val before = AreaNames.inherit(emptyMap(), listOf(Triple(101L, "area 1", lawn), Triple(102L, "Area B", shed)), 1_000L)
        val named = before + (101L to before.getValue(101L).copy(name = "Area A", manual = true))
        // Remapped: new identifier, slightly different outline, the robot's own name.
        val after = AreaNames.inherit(named, listOf(Triple(205L, "area 3", square(0.3, 0.2, 5.8)), Triple(102L, "Area B", shed)), 2_000L)
        assertEquals("Area A", after.getValue(205L).name)
        assertTrue(after.getValue(205L).manual)
        assertNull("the replaced area forgotten", after[101L])
        // The robot's own names are taken over too: an area renamed only in the Mammotion app keeps its name when remapped.
        val shedAgain = AreaNames.inherit(after, listOf(Triple(205L, "area 3", lawn), Triple(310L, "area 4", square(20.2, 0.1))), 3_000L)
        assertEquals("Area B", shedAgain.getValue(310L).name)
    }

    @Test fun aNewAreaElsewhereKeepsItsOwnNameAndAnUnnamedAreaFollowsTheRobot() {
        val known = AreaNames.inherit(emptyMap(), listOf(Triple(101L, "Area D", lawn)), 1_000L)
        val after = AreaNames.inherit(known, listOf(Triple(101L, "Renamed on the robot", lawn), Triple(400L, "Area C", square(50.0, 50.0))), 2_000L)
        assertEquals("Area C", after.getValue(400L).name)
        assertFalse(after.getValue(400L).manual)
        assertEquals("Renamed on the robot", after.getValue(101L).name)
    }

    /** Re-sync after changes: the sync records the new zone, reads the map with both, then deletes the former one. */
    @Test fun aReSyncedAreaKeepsItsAppNameWhenTheNewOneIsRecordedBeforeTheOldIsDeleted() {
        val named = mapOf(101L to AreaNames.Entry(101L, "Area A", true, lawn, 1_000L))
        val corrected = square(0.2, 0.0, 6.3)
        val both = AreaNames.inherit(named, listOf(Triple(101L, "area 1", lawn), Triple(205L, "area 7", corrected)), 2_000L)
        assertFalse("both there: nothing taken yet", both.getValue(205L).manual)
        val after = AreaNames.inherit(both, listOf(Triple(205L, "area 7", corrected)), 3_000L)
        assertEquals("Area A", after.getValue(205L).name)
        assertTrue(after.getValue(205L).manual)
        assertNull(after[101L])
    }

    /** Delete-first re-sync: former zone deleted, phone copy kept meanwhile, then the new zone recorded and the copy dropped. */
    @Test fun aDeleteFirstReSyncKeepsTheAppNameThroughThePhoneCopy() {
        val named = mapOf(101L to AreaNames.Entry(101L, "Area A", true, lawn, 1_000L))
        val copy = AreaNames.inherit(named, listOf(Triple(-1_000_031L, "Area A", lawn)), 2_000L)
        assertEquals("Area A", copy.getValue(-1_000_031L).name)
        val both = AreaNames.inherit(copy, listOf(Triple(-1_000_031L, "Area A", lawn), Triple(310L, "area 8", lawn)), 3_000L)
        val after = AreaNames.inherit(both, listOf(Triple(310L, "area 8", lawn)), 4_000L)
        assertEquals("Area A", after.getValue(310L).name)
    }

    @Test fun anAreaRecordedElsewhereMeanwhileDoesNotTakeTheName() {
        val named = mapOf(101L to AreaNames.Entry(101L, "Area A", true, lawn, 1_000L))
        val both = AreaNames.inherit(named, listOf(Triple(101L, "area 1", lawn), Triple(400L, "Area C", shed)), 2_000L)
        val after = AreaNames.inherit(both, listOf(Triple(400L, "Area C", shed)), 3_000L)
        assertEquals("Area C", after.getValue(400L).name)
        assertFalse(after.getValue(400L).manual)
    }

    @Test fun theSyncPassesTheNameStraightToTheRecordedArea() {
        AreaNames.load(dir)
        AreaNames.observe(RobotMap(listOf(MapShape(101L, 0, lawn, "area 1")), true, "BLE"), emptyList())
        assertTrue(AreaNames.rename(101L, "Area A", lawn))
        assertTrue(AreaNames.transfer(205L, listOf(101L), lawn))
        assertEquals("Area A", AreaNames.appName(205L))
        assertFalse("nothing to take over", AreaNames.transfer(206L, listOf(999L), lawn))
    }

    @Test fun overlapIsIntersectionOverUnion() {
        assertEquals(1.0, AreaNames.overlap(lawn, lawn), 1e-9)
        assertEquals(0.0, AreaNames.overlap(lawn, shed), 1e-9)
        assertEquals(1.0 / 3, AreaNames.overlap(square(0.0, 0.0, 2.0), listOf(Point(1.0, 0.0), Point(3.0, 0.0), Point(3.0, 2.0), Point(1.0, 2.0))), 1e-9)
    }

    @Test fun unloadedStoreRemembersNothingFromMaps() {
        // Other tests build maps without loading the store: no name may leak between them.
        val field = AreaNames::class.java.getDeclaredField("dir").apply { isAccessible = true }
        field.set(AreaNames, null)
        val before = AreaNames.entries
        AreaNames.observe(RobotMap(listOf(MapShape(999L, 0, lawn, "X")), true, "t"), emptyList())
        assertSame(before, AreaNames.entries)
    }
}
