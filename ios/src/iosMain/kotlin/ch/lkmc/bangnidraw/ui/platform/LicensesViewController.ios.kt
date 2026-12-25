package ch.lkmc.bangnidraw.ui.platform

import ch.lkmc.bangnidraw.AppStrings
import ch.lkmc.bangnidraw.IosFiles
import ch.lkmc.bangnidraw.R
import java.io.File
import kotlinx.cinterop.ObjCAction
import kotlinx.cinterop.ObjCSignatureOverride
import kotlinx.cinterop.readValue
import platform.CoreGraphics.CGRectZero
import platform.Foundation.NSIndexPath
import platform.UIKit.UIBarButtonItem
import platform.UIKit.UIBarButtonSystemItem
import platform.UIKit.UIColor
import platform.UIKit.UIEdgeInsetsMake
import platform.UIKit.UIFont
import platform.UIKit.UIFontTextStyleFootnote
import platform.UIKit.UITableView
import platform.UIKit.UITableViewCell
import platform.UIKit.UITableViewCellAccessoryType
import platform.UIKit.UITableViewCellStyle
import platform.UIKit.UITableViewController
import platform.UIKit.UITableViewStyle
import platform.UIKit.UITextView
import platform.UIKit.UIViewController
import platform.UIKit.labelColor
import platform.UIKit.navigationItem
import platform.UIKit.navigationController
import platform.UIKit.row
import platform.UIKit.systemBackgroundColor
import platform.darwin.NSInteger
import platform.objc.sel_registerName

/** One component of the notices file, which `renderThirdPartyNotices` writes. */
private class Notice(section: String) {
    private val lines = section.lines()
    val title = lines[0]
    val license = lines.getOrElse(LICENSE_LINE) { "" }
    val text = section.trim()
}

/**
 * The bundled third-party notices: every component, and its full texts one
 * tap away, as Android's `LicensesActivity` lists them.
 */
internal class LicensesViewController : UITableViewController(UITableViewStyle.UITableViewStylePlain) {
    private val notices = File(IosFiles.bundle, NOTICES).readText()
        .split("\n$SEPARATOR\n")
        .drop(1) // the heading above the first component
        .map(::Notice)

    override fun viewDidLoad() {
        super.viewDidLoad()
        title = AppStrings.get(R.string.open_source_licenses)
        navigationItem.rightBarButtonItem = UIBarButtonItem(
            barButtonSystemItem = UIBarButtonSystemItem.UIBarButtonSystemItemDone,
            target = this,
            action = sel_registerName("done"),
        )
    }

    override fun tableView(tableView: UITableView, numberOfRowsInSection: NSInteger): NSInteger =
        notices.size.toLong()

    @ObjCSignatureOverride
    override fun tableView(tableView: UITableView, cellForRowAtIndexPath: NSIndexPath): UITableViewCell {
        val notice = notices[cellForRowAtIndexPath.row.toInt()]
        val cell = tableView.dequeueReusableCellWithIdentifier(CELL)
            ?: UITableViewCell(UITableViewCellStyle.UITableViewCellStyleSubtitle, CELL)
        cell.textLabel?.text = notice.title
        cell.textLabel?.numberOfLines = 0
        cell.detailTextLabel?.text = notice.license
        cell.detailTextLabel?.numberOfLines = 0
        cell.accessoryType = UITableViewCellAccessoryType.UITableViewCellAccessoryDisclosureIndicator
        return cell
    }

    @ObjCSignatureOverride
    override fun tableView(tableView: UITableView, didSelectRowAtIndexPath: NSIndexPath) {
        val notice = notices[didSelectRowAtIndexPath.row.toInt()]
        navigationController?.pushViewController(NoticeViewController(notice), animated = true)
    }

    @ObjCAction
    fun done() = dismissViewControllerAnimated(true, null)
}

private class NoticeViewController(private val notice: Notice) : UIViewController(nibName = null, bundle = null) {

    override fun loadView() {
        title = notice.title
        view = UITextView(CGRectZero.readValue(), textContainer = null).apply {
            text = notice.text
            font = UIFont.preferredFontForTextStyle(UIFontTextStyleFootnote)
            adjustsFontForContentSizeCategory = true
            textColor = UIColor.labelColor
            backgroundColor = UIColor.systemBackgroundColor
            setEditable(false)
            textContainerInset = UIEdgeInsetsMake(16.0, 12.0, 16.0, 12.0)
        }
    }
}

private const val NOTICES = "Third-Party-Notices.txt"
private const val CELL = "notice"
private const val LICENSE_LINE = 2

/** `scripts/android_notices.py render` puts this line above each component. */
private val SEPARATOR = "=".repeat(72)
