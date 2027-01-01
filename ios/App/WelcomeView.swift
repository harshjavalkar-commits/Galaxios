import SwiftUI

/// The note for someone who hasn't set up a watch yet. It shows once.
struct WelcomeView: View {
    let done: () -> Void

    static let seenKey = "welcomeSeen"
    private static let guide = URL(string: "https://github.com/sherifrahim/galaxios/blob/main/SETUP.md")!

    /// Never for someone whose watch is already here, also when they update from a version without this note.
    nonisolated static func isDue(seen: Bool, hasWatch: Bool) -> Bool { !seen && !hasWatch }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 26) {
                VStack(spacing: 10) {
                    Image(systemName: "applewatch.radiowaves.left.and.right")
                        .font(.system(size: 54))
                        .foregroundStyle(.tint)
                    Text("Welcome to Galaxios")
                        .font(.largeTitle.bold())
                    Text("Your watch and your iPhone, together.")
                        .foregroundStyle(.secondary)
                }
                .multilineTextAlignment(.center)
                .frame(maxWidth: .infinity)
                .padding(.top, 44)

                step(
                    "No Android Phone?", symbol: "sparkles", color: .orange,
                    "Try this on the watch's welcome screen: tap the Wear icon about 5 times, then hold it for 3 to 4 seconds. It should skip to the home screen."
                )
                step(
                    "Install Galaxios on the Watch", symbol: "laptopcomputer", color: .blue,
                    "You need a computer for this, once. The setup guide takes you through it."
                )
                step(
                    "Pair Them", symbol: "link", color: .green,
                    "In Galaxios on the watch, tap Connect. Then tap Galaxios in Settings > Bluetooth on this iPhone."
                )
            }
            .padding(.horizontal, 28)
            .padding(.bottom, 24)
        }
        .safeAreaInset(edge: .bottom) {
            VStack(spacing: 14) {
                Button(action: done) {
                    Text("Get Started").font(.headline).frame(maxWidth: .infinity).padding(.vertical, 6)
                }
                .buttonStyle(.borderedProminent)
                Link("Open the Setup Guide", destination: Self.guide)
            }
            .padding(.horizontal, 28)
            .padding(.vertical, 14)
            .background(.bar)
        }
    }

    private func step(_ title: String, symbol: String, color: Color, _ text: String) -> some View {
        HStack(alignment: .top, spacing: 16) {
            Image(systemName: symbol)
                .font(.title2)
                .foregroundStyle(color)
                .frame(width: 36)
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 3) {
                Text(title).font(.headline)
                Text(text).font(.subheadline).foregroundStyle(.secondary)
            }
        }
        .accessibilityElement(children: .combine)
    }
}
