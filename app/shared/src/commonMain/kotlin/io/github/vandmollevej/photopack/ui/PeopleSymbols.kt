package io.github.vandmollevej.photopack.ui

import androidx.compose.ui.graphics.vector.ImageVector

/**
 * The Material Symbols of People and Face training, besides those in [Symbols] (the person and the face of the menu). The
 * same rules as there: outlined, weight 400, not filled, 24 px, the path taken from Google's repository
 * (https://github.com/google/material-design-icons, Apache License 2.0).
 */
internal object PeopleSymbols {
    /** The question mark in front of a face that nobody has named yet (requirement R47). */
    val QuestionMark: ImageVector by lazy {
        materialSymbol(
            "question_mark",
            "M424-320q0-81 14.5-116.5T500-514q41-36 62.5-62.5T584-637q0-41-27.5-68T480-732q-51 0-77.5 31T365-638l-103-44q21-64 77-111t141-47q105 0 161.5 58.5T698-641q0 50-21.5 85.5T609-475q-49 47-59.5 71.5T539-320H424Zm56 240q-33 0-56.5-23.5T400-160q0-33 23.5-56.5T480-240q33 0 56.5 23.5T560-160q0 33-23.5 56.5T480-80Z",
        )
    }

    /** The button that asks face by face with a swipe. */
    val Swipe: ImageVector by lazy {
        materialSymbol("swap_horiz", "M280-160 80-360l200-200 56 57-103 103h287v80H233l103 103-56 57Zm400-240-56-57 103-103H440v-80h287L624-743l56-57 200 200-200 200Z")
    }

    /** In front of the day a person was born or died: it opens the calendar. */
    val Calendar: ImageVector by lazy {
        materialSymbol(
            "calendar_today",
            "M200-80q-33 0-56.5-23.5T120-160v-560q0-33 23.5-56.5T200-800h40v-80h80v80h320v-80h80v80h40q33 0 56.5 23.5T840-720v560q0 33-23.5 56.5T760-80H200Zm0-80h560v-400H200v400Zm0-480h560v-80H200v80Zm0 0v-80 80Z",
        )
    }

    /** The cross of somebody who has died (drawn here: Material Symbols has no Latin cross). */
    val Cross: ImageVector by lazy {
        materialSymbol("cross", "M440-120v-480H240v-80h200v-160h80v160h200v80H520v480h-80Z")
    }

    /** People who are not recognised. */
    val PersonOff: ImageVector by lazy { materialSymbol("person_off", "m813-61-99-99H160v-94q0-38 19-65t49-41q60-27 115.5-42T455-419L61-813l43-43 752 752-43 43ZM220-220h434L515-359q-8-1-17-1h-18q-57 0-111 11.5T252-306q-14 7-23 21.5t-9 30.5v34Zm511-140q31 14 50 41t19 65v8L657-389q18 6 36.5 13.5T731-360ZM550-496l-48-48q30-7 49-31t19-56q0-38-26-64t-64-26q-32 0-56 19t-31 49l-48-48q19-38 55.5-59t79.5-21q63 0 106.5 43.5T630-631q0 43-21 79.5T550-496Zm104 276H220h434ZM448-599Z") }

    /** Links people who may be the same; also drawn between them. */
    val Link: ImageVector by lazy { materialSymbol("link", "M450-280H280q-83 0-141.5-58.5T80-480q0-83 58.5-141.5T280-680h170v60H280q-58.33 0-99.17 40.76-40.83 40.77-40.83 99Q140-422 180.83-381q40.84 41 99.17 41h170v60ZM325-450v-60h310v60H325Zm185 170v-60h170q58.33 0 99.17-40.76 40.83-40.77 40.83-99Q820-538 779.17-579q-40.84-41-99.17-41H510v-60h170q83 0 141.5 58.5T880-480q0 83-58.5 141.5T680-280H510Z") }

    val Shuffle: ImageVector by lazy { materialSymbol("shuffle", "M576-160v-60h120L522-393l42-43 176 174v-121h60v223H576Zm-374 0-42-43 538-537H576v-60h224v223h-60v-120L202-160Zm193-363L160-757l43-43 235 234-43 43Z") }

    /** "No, it is not this person". */
    val Close: ImageVector by lazy {
        materialSymbol("close", "m256-200-56-56 224-224-224-224 56-56 224 224 224-224 56 56-224 224 224 224-56 56-224-224-224 224Z")
    }
}
