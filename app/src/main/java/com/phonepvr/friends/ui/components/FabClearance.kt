package com.phonepvr.friends.ui.components

import androidx.compose.ui.unit.dp

/**
 * Blank space to leave below the last item of a list that has a floating
 * action button over it. Without it the last row stops behind the button and
 * its own controls (the call icon on Calls) can't be tapped.
 *
 * A Scaffold FAB is 56dp tall and sits 16dp above the content's bottom edge, so
 * it covers the bottom 72dp. Another 16dp keeps the last row from touching it,
 * as Material's guidance for FAB screens suggests.
 */
val FabClearance = 88.dp
