import SwiftUI

/// On the summary: what came from Google's cloud, and the way to set it up.
struct GoogleHealthCard: View {
    @ObservedObject var google: GoogleHealthSync
    @State private var showsSettings = false

    var body: some View {
        Button { showsSettings = true } label: {
            HStack(spacing: 12) {
                Image(systemName: "cloud.fill")
                    .font(.title3)
                    .foregroundStyle(.blue)
                    .frame(width: 40, height: 40)
                    .background(Color(.tertiarySystemFill), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                VStack(alignment: .leading, spacing: 2) {
                    Text("Google Health").font(.headline)
                    Text(GoogleHealthSettings.message(google)).font(.subheadline).foregroundStyle(.secondary)
                }
                Spacer(minLength: 0)
                Image(systemName: "chevron.right").foregroundStyle(.tertiary)
            }
            .card()
        }
        .buttonStyle(.plain)
        .sheet(isPresented: $showsSettings) { GoogleHealthSettings(google: google) }
    }
}

struct GoogleHealthSettings: View {
    @ObservedObject var google: GoogleHealthSync
    @Environment(\.dismiss) private var dismiss

    static func message(_ google: GoogleHealthSync) -> String {
        switch google.state {
        case .signedOut: "Sleep stages, blood oxygen and more from a Pixel Watch"
        case .syncing: "Syncing…"
        case .needsSignIn: "Sign in again: Google ends test sign-ins after 7 days."
        case .failed(let reason): reason
        case .signedIn:
            if let last = google.lastSync {
                "Synced \(last.formatted(.relative(presentation: .named))), \(google.lastCount) samples"
            } else {
                "Signed in"
            }
        }
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Text(Self.message(google))
                    if google.missesScopes {
                        Text("Some data isn't allowed, such as ECGs or cardio fitness added in a newer version. Sign in again and leave every box ticked to get it.")
                            .font(.footnote).foregroundStyle(.secondary)
                    }
                } footer: {
                    Text("Copies sleep stages, blood oxygen, heart rate variability, resting heart rate, breathing rate and cardio fitness from Google's cloud to Apple Health. ECGs become PDFs in Files › Galaxios › ECG, because Health takes ECGs only from Apple Watch. Health keeps HRV as SDNN; Google measures RMSSD, so those numbers run a little different.")
                }
                Section {
                    TextField("123-abc.apps.googleusercontent.com", text: $google.clientId)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .font(.footnote.monospaced())
                } header: {
                    Text("iOS OAuth client ID")
                } footer: {
                    Text("From your own Google Cloud project, with the Google Health API turned on and you as a test user. docs/google-health.md in the Galaxios repository walks through it.")
                }
                Section {
                    if google.isSignedIn && google.state != .needsSignIn {
                        Button("Sync now") { Task { await google.sync() } }
                            .disabled(google.state == .syncing)
                        if google.missesScopes {
                            Button("Sign in again to allow everything") { signIn() }
                        }
                        Button("Sign out", role: .destructive) { google.signOut() }
                    } else {
                        Button("Sign in with Google") { signIn() }
                        .disabled(GoogleAuth.redirectScheme(clientId: google.clientId) == nil)
                    }
                }
            }
            .navigationTitle("Google Health")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { Button("Done") { dismiss() } }
        }
    }

    private func signIn() {
        guard let anchor = Self.window else { return }
        Task { await google.signIn(anchor: anchor) }
    }

    private static var window: UIWindow? {
        UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
            .flatMap(\.windows).first { $0.isKeyWindow }
    }
}
