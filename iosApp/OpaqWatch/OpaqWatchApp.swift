import SwiftUI

/// Opaq on Apple Watch: who's where, and pause, resume or update your location.
/// The watch holds no keys and makes no network requests; everything comes from the paired iPhone
/// (see OpaqWatchBridge.swift there) and every change is made there.
@main
struct OpaqWatchApp: App {
    @StateObject private var model = WatchModel()

    var body: some Scene {
        WindowGroup {
            ContentView()
                .environmentObject(model)
        }
    }
}
