package com.jpage4500.devicemanager.ui.components

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import com.jpage4500.devicemanager.resources.*
import com.jpage4500.devicemanager.ui.theme.*

/**
 * a popup menu styled after a native desktop context menu.
 *
 * **Not Material3's `DropdownMenu`**, for two reasons that can't be worked around from outside it: it
 * forces a 48dp minimum item height through an internal `sizeIn` applied *after* the caller's
 * modifier, so it can't be shrunk to the ~24dp a desktop menu uses; and it highlights with a ripple
 * rather than the inset rounded pill the platform draws. Ported from FileExplorerKMP.
 *
 * [offset] is measured from the top-left of whatever this is composed inside — so a menu opened at
 * the pointer has to be composed **inside the thing that was clicked**, not beside it. A menu placed
 * in a list's container and offset by a position measured within a row lands at the top of the list.
 *
 * items dismiss the menu themselves, so a call site doesn't have to unset its own flag.
 */
@Composable
fun AppPopupMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset.Zero,
    content: @Composable AppMenuScope.() -> Unit,
) {
    if (!expanded) return
    val density = LocalDensity.current
    val positionProvider = remember(offset, density) {
        PointerPositionProvider(with(density) { IntOffset(offset.x.roundToPx(), offset.y.roundToPx()) })
    }
    val scope = remember(onDismissRequest) { AppMenuScope(onDismissRequest) }
    val maxHeight = menuMaxHeight()

    Popup(
        popupPositionProvider = positionProvider,
        onDismissRequest = onDismissRequest,
        properties = PopupProperties(focusable = true),
    ) {
        MenuSurface(maxHeight, modifier) { scope.content() }
    }
}

/**
 * how tall a menu may be before it scrolls.
 *
 * a popup is drawn inside its own window's layer, so a menu taller than that window is simply cut
 * off — and a dialog's window is only as tall as the form in it. Scroll instead of clipping.
 */
@Composable
private fun menuMaxHeight(): Dp {
    val density = LocalDensity.current
    val container = LocalWindowInfo.current.containerSize.height
    if (container <= 0) return Dp.Infinity
    return (with(density) { container.toDp() } - Dimens.gapLarge).coerceAtLeast(Dimens.menuItemHeight * 4)
}

/** the panel a menu is drawn on, shared by a menu and any submenu it opens. */
@Composable
private fun MenuSurface(maxHeight: Dp, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(Dimens.menuCorner)
    Box(Modifier.heightIn(max = maxHeight).verticalScroll(rememberScrollState())) {
        Column(
            modifier = modifier
                .shadow(Dimens.menuShadow, shape)
                .clip(shape)
                .background(Colors.menuBg)
                .border(Dp.Hairline, Colors.menuBorder, shape)
                .width(IntrinsicSize.Max)
                .widthIn(min = Dimens.menuMinWidth)
                .padding(vertical = Dimens.menuVerticalPadding),
            content = content,
        )
    }
}

class AppMenuScope internal constructor(private val dismiss: () -> Unit) {

    /**
     * which submenu of *this* menu is open, by its label. Hovering any other item closes it, the way
     * a native menu does — a submenu gets a scope of its own, so its items only ever close their own
     * children.
     */
    private var openSubmenu by mutableStateOf<String?>(null)

    /**
     * @param shortcut drawn right-aligned, as a menu bar shows a key equivalent
     * @param leading drawn before the text — a device's status icon, say — and handed the colour
     *   the text is using, so a tinted icon dims when the row is disabled and turns over with it
     *   when it highlights, rather than staying dark on the highlight
     */
    @Composable
    fun Item(
        text: String,
        enabled: Boolean = true,
        shortcut: String? = null,
        leading: (@Composable (Color) -> Unit)? = null,
        onClick: () -> Unit,
    ) {
        val interaction = remember { MutableInteractionSource() }
        val hovered by interaction.collectIsHoveredAsState()
        // moving onto a plain item is what puts an open submenu away
        LaunchedEffect(hovered) { if (hovered) openSubmenu = null }
        val highlighted = hovered && enabled

        MenuItemRow(
            text = text,
            enabled = enabled,
            highlighted = highlighted,
            interaction = interaction,
            leading = leading,
            onClick = {
                dismiss()
                onClick()
            },
            trailing = shortcut?.let { key ->
                {
                    Text(
                        text = key,
                        style = MaterialTheme.typography.bodyMedium,
                        fontSize = Dimens.menuTextSize,
                        color = if (highlighted) Colors.menuHighlightText else Colors.secondaryText,
                        maxLines = 1,
                    )
                }
            },
        )
    }

    /**
     * an item that opens a menu of its own beside it, on hover or on click. Ported from FileExplorerKMP.
     *
     * the submenu is a nested [Popup], which is what keeps it from being clipped by this menu's
     * bounds. It is deliberately **not focusable**: this menu stays the focused layer, so a click
     * anywhere outside both still dismisses the whole thing, while a click *inside* the submenu
     * reaches the item rather than dismissing the parent out from under it.
     */
    @Composable
    fun Submenu(
        text: String,
        enabled: Boolean = true,
        content: @Composable AppMenuScope.() -> Unit,
    ) {
        val interaction = remember { MutableInteractionSource() }
        val hovered by interaction.collectIsHoveredAsState()
        LaunchedEffect(hovered) { if (hovered) openSubmenu = text }
        val open = enabled && openSubmenu == text
        // stays lit while its submenu is up, even though the pointer has moved off it
        val highlighted = enabled && (hovered || open)
        // the first submenu item lines up with this row, so the popup starts above it by its own padding
        val topPadding = with(LocalDensity.current) { Dimens.menuVerticalPadding.roundToPx() }
        val positionProvider = remember(topPadding) { SubmenuPositionProvider(topPadding) }
        val child = remember(dismiss) { AppMenuScope(dismiss) }
        val maxHeight = menuMaxHeight()

        // the Box is what the popup anchors to: it spans the menu's full width, so the submenu opens
        // at the menu's edge rather than at the end of the text
        Box(Modifier.fillMaxWidth()) {
            MenuItemRow(
                text = text,
                enabled = enabled,
                highlighted = highlighted,
                interaction = interaction,
                leading = null,
                onClick = { openSubmenu = text },
                trailing = {
                    AppIcon(
                        res = Res.drawable.arrow_right,
                        size = Dimens.menuChevronSize,
                        tint = if (highlighted) Colors.menuHighlightText else Colors.secondaryText,
                    )
                },
            )
            if (open) {
                Popup(
                    popupPositionProvider = positionProvider,
                    properties = PopupProperties(focusable = false, dismissOnClickOutside = false),
                ) {
                    MenuSurface(maxHeight) { child.content() }
                }
            }
        }
    }

    /**
     * one row of a menu: the highlight pill, an optional leading icon, the label, and whatever goes
     * on the trailing edge — a shortcut on an item, a chevron on a submenu.
     */
    @Composable
    private fun MenuItemRow(
        text: String,
        enabled: Boolean,
        highlighted: Boolean,
        interaction: MutableInteractionSource,
        leading: (@Composable (Color) -> Unit)?,
        onClick: () -> Unit,
        trailing: (@Composable () -> Unit)?,
    ) {
        val contentColor = when {
            !enabled -> Colors.menuDisabledText
            highlighted -> Colors.menuHighlightText
            else -> Colors.primaryText
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimens.menuItemInset)
                .height(Dimens.menuItemHeight)
                .clip(RoundedCornerShape(Dimens.menuItemCorner))
                .background(if (highlighted) Colors.menuHighlight else Color.Transparent)
                .hoverable(interaction, enabled = enabled)
                .plainClickable(enabled = enabled, onClick = onClick)
                .padding(horizontal = Dimens.menuTextPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leading != null) {
                leading(contentColor)
                Spacer(Modifier.width(Dimens.menuIconSpacing))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                fontSize = Dimens.menuTextSize,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (trailing != null) {
                // the spacer is what makes IntrinsicSize.Max size the menu to its widest *item*
                Spacer(Modifier.width(Dimens.menuTrailingGap).weight(1f))
                trailing()
            }
        }
    }

    /**
     * a heading over the items under it — what the group is, not one of the choices.
     *
     * Not clickable and not hoverable, which is what tells it apart from a disabled item.
     */
    @Composable
    fun Header(text: String) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            fontSize = Dimens.menuHeaderSize,
            color = Colors.secondaryText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(
                start = Dimens.menuItemInset + Dimens.menuTextPadding,
                end = Dimens.menuTextPadding,
                top = Dimens.menuSeparatorSpacing,
                bottom = Dimens.menuSeparatorSpacing,
            ),
        )
    }

    /**
     * a line between groups of items.
     *
     * `Dimens.hairline` rather than `Dp.Hairline`: the latter is 0.dp, which a border draws as one
     * pixel but a `height()` lays out as nothing — the separators were only ever their padding.
     */
    @Composable
    fun Separator() {
        Box(
            Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = Dimens.menuSeparatorInset,
                    vertical = Dimens.menuSeparatorSpacing,
                )
                .height(Dimens.hairline)
                .background(Colors.menuSeparator),
        )
    }
}

/**
 * puts a submenu beside the row that opened it: to its right, or folded back over the parent menu
 * when there is no room left on that side. [topPadding] lifts it by the panel's own padding so its
 * first item lines up with that row.
 */
private class SubmenuPositionProvider(private val topPadding: Int) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        var x = anchorBounds.right
        if (x + popupContentSize.width > windowSize.width) {
            x = (anchorBounds.left - popupContentSize.width).coerceAtLeast(0)
        }
        val y = (anchorBounds.top - topPadding)
            .coerceAtMost((windowSize.height - popupContentSize.height).coerceAtLeast(0))
            .coerceAtLeast(0)
        return IntOffset(x, y)
    }
}

/**
 * puts a popup at the pointer, and keeps it on screen.
 *
 * off the right edge it is pulled back flush; off the bottom it flips to sit *above* the pointer,
 * which is what a native menu does rather than letting the last item fall off. Shared with
 * [CellTooltip], which wants exactly the same two rules.
 */
internal class PointerPositionProvider(private val offset: IntOffset) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        var x = anchorBounds.left + offset.x
        var y = anchorBounds.top + offset.y
        if (x + popupContentSize.width > windowSize.width) {
            x = (windowSize.width - popupContentSize.width).coerceAtLeast(0)
        }
        if (y + popupContentSize.height > windowSize.height) {
            y = (y - popupContentSize.height).coerceAtLeast(0)
        }
        return IntOffset(x, y)
    }
}
