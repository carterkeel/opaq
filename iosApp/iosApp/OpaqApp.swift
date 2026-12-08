import CryptoKit
import SwiftUI
import UIKit
import WidgetKit
import OpaqUI

/// Hosts the shared Compose screens. Everything else lives in Kotlin (`OpaqIos`).
@main
struct OpaqApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var appDelegate

    var body: some Scene {
        WindowGroup {
            ComposeView()
                .ignoresSafeArea()
                .onOpenURL { url in _ = OpaqIos.shared.handleUrl(url: url.absoluteString) }
        }
    }
}

final class AppDelegate: NSObject, UIApplicationDelegate {
    /// Also runs when iOS relaunches the app in the background for a significant location change.
    func application(_ application: UIApplication,
                     didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
        // Post-quantum sealed DMs need CryptoKit's ML-KEM (iOS 26+). Set before the engine starts,
        // so it makes this phone's ML-KEM key on first run. Older iOS stays on the classical seal.
        #if compiler(>=6.2)
        if #available(iOS 26.0, *) { MlKemPlatform.shared.bridge = CryptoKitMlKem() }
        #endif
        OpaqIos.shared.start()
        // The Control Center toggle (OpaqControls) reads whether sharing is on from the App Group.
        OpaqShortcuts.shared.watchSharing { on in
            OpaqSharedState.save(sharing: on.boolValue)
            if #available(iOS 18.0, *) { ControlCenter.shared.reloadControls(ofKind: OpaqControlKind.sharing) }
        }
        // Lets Shortcuts and Siri offer the circle actions ("Pause Family in Opaq") with the circles
        // this phone has now. Done again whenever the app comes to the front, after circles change.
        OpaqWatchBridge.shared.start()
        OpaqAppShortcuts.updateAppShortcutParameters()
        NotificationCenter.default.addObserver(forName: UIApplication.didBecomeActiveNotification, object: nil, queue: .main) { _ in
            OpaqAppShortcuts.updateAppShortcutParameters()
        }
        return true
    }
}

private struct ComposeView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController { OpaqIosKt.MainViewController() }
    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}

#if compiler(>=6.2)
/// ML-KEM-768 for the shared code (`MlKemBridge`). Keys are 64-byte seeds (d || z), the same form
/// BouncyCastle takes on Android, so backups move between platforms.
@available(iOS 26.0, *)
final class CryptoKitMlKem: NSObject, MlKemBridge {
    func publicKey(seed: Data) -> Data? {
        (try? MLKEM768.PrivateKey(seedRepresentation: seed, publicKey: nil))?.publicKey.rawRepresentation
    }

    /// The ciphertext followed by the 32-byte shared secret.
    func encapsulate(publicKey: Data) -> Data? {
        guard let key = try? MLKEM768.PublicKey(rawRepresentation: publicKey),
              let result = try? key.encapsulate() else { return nil }
        return result.encapsulated + result.sharedSecret.withUnsafeBytes { Data($0) }
    }

    func decapsulate(seed: Data, ciphertext: Data) -> Data? {
        guard let key = try? MLKEM768.PrivateKey(seedRepresentation: seed, publicKey: nil),
              let secret = try? key.decapsulate(ciphertext) else { return nil }
        return secret.withUnsafeBytes { Data($0) }
    }
}
#endif
