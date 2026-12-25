import BangniKit
import UIKit

/// Hosts the shared Compose UI and answers UIKit's questions about the bars,
/// the screen edges and the keyboard with what `AppHost` says.
final class RootViewController: UIViewController {
    private let host = AppHost()

    override func viewDidLoad() {
        super.viewDidLoad()
        // Shows until Compose has read the theme, like Android's launch window.
        view.backgroundColor = UIColor(named: "LaunchBackground")

        let compose = host.viewController
        addChild(compose)
        compose.view.frame = view.bounds
        compose.view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        view.addSubview(compose.view)
        compose.didMove(toParent: self)

        host.onChromeChanged = { [weak self] in self?.updateChrome() }
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        becomeFirstResponder()
    }

    private func updateChrome() {
        UIView.animate(withDuration: 0.25) { self.setNeedsStatusBarAppearanceUpdate() }
        setNeedsUpdateOfHomeIndicatorAutoHidden()
        setNeedsUpdateOfScreenEdgesDeferringSystemGestures()
    }

    // MARK: Bars and edges

    override var prefersStatusBarHidden: Bool { host.isImmersive }
    override var preferredStatusBarStyle: UIStatusBarStyle { host.isDark ? .lightContent : .darkContent }
    override var prefersHomeIndicatorAutoHidden: Bool { host.isImmersive }

    /// On the canvas a system edge gesture takes a second swipe, so a stroke
    /// can start there.
    override var preferredScreenEdgesDeferringSystemGestures: UIRectEdge { host.isImmersive ? .all : [] }

    // These answers are this controller's, not its Compose child's.
    override var childForStatusBarHidden: UIViewController? { nil }
    override var childForStatusBarStyle: UIViewController? { nil }
    override var childForHomeIndicatorAutoHidden: UIViewController? { nil }
    override var childForScreenEdgesDeferringSystemGestures: UIViewController? { nil }

    // MARK: Hardware keyboard

    override var canBecomeFirstResponder: Bool { true }

    override func pressesBegan(_ presses: Set<UIPress>, with event: UIPressesEvent?) {
        let unhandled = host.pressesBegan(presses: presses)
        if !unhandled.isEmpty { super.pressesBegan(unhandled, with: event) }
    }

    override func pressesEnded(_ presses: Set<UIPress>, with event: UIPressesEvent?) {
        let unhandled = host.pressesEnded(presses: presses)
        if !unhandled.isEmpty { super.pressesEnded(unhandled, with: event) }
    }

    override func pressesCancelled(_ presses: Set<UIPress>, with event: UIPressesEvent?) {
        let unhandled = host.pressesEnded(presses: presses)
        if !unhandled.isEmpty { super.pressesCancelled(unhandled, with: event) }
    }
}
