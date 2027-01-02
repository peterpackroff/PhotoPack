package io.github.vandmollevej.photopack.domain

import kotlin.test.Test
import kotlin.test.assertEquals

class MenuActionsTest {
    private val opened = mutableListOf<Route>()
    private var loggedOut = 0
    private val actions = MenuActions(onOpen = { opened += it }, onLogOut = { loggedOut++ })

    @Test
    fun theMenuHasTheItemsInTheOrderOfRequirementR65() {
        assertEquals(
            listOf(
                MenuItem.Favourites,
                MenuItem.Sharing,
                MenuItem.SharedItems,
                MenuItem.Geotags,
                MenuItem.People,
                MenuItem.Tags,
                MenuItem.FaceTraining,
                MenuItem.CheckFaces,
                MenuItem.SwipeFaces,
                MenuItem.WhoIsIt,
                MenuItem.LogOut,
                MenuItem.Settings,
                MenuItem.Help,
            ),
            MenuItem.entries.toList(),
        )
    }

    @Test
    fun everyScreenIsOpenedByExactlyOneItem() {
        val routes = MenuItem.entries.mapNotNull { it.route }
        assertEquals(routes.size, routes.toSet().size)
        assertEquals(Route.entries.toSet() - Route.RecycleBin, routes.toSet()) // Opened from Settings.
    }

    @Test
    fun choosingAnItemOpensItsOwnScreenAndNothingElse() {
        MenuItem.entries.filter { it != MenuItem.LogOut }.forEach { item ->
            opened.clear()
            actions.choose(item)
            assertEquals(listOf(item.route), opened.toList(), item.name)
        }
        assertEquals(0, loggedOut)
    }

    @Test
    fun logOutLogsOutAndOpensNoScreen() {
        actions.choose(MenuItem.LogOut)
        assertEquals(1, loggedOut)
        assertEquals(0, opened.size)
    }
}
