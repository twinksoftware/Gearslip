package app.seb3thehacker.gearslip.ui

import androidx.compose.runtime.Composable
import app.seb3thehacker.gearslip.R

/** F-Droid updates this build, so there is nothing about updates to show. */
@Composable
fun UpdateCard() = Unit

@Composable
internal fun UpdateRow(onOpen: () -> Unit) = Unit

@Composable
internal fun UpdatePage() = Unit

@Composable
internal fun UpdateModeChoices(offSub: Int = R.string.update_mode_off_sub, cards: Boolean = false, onChange: () -> Unit = {}) = Unit
