import SwiftUI

struct NotificationsView: View {
    @Environment(ConnectionManager.self) private var connection
    @State private var choosingApps = false
    @AppStorage("sensitiveCodesHintDismissed") private var hintDismissed = false

    private var service: NotificationService { connection.notifications }

    var body: some View {
        @Bindable var service = service

        Group {
            if service.items.isEmpty {
                emptyState
            } else {
                ScrollView {
                    LazyVStack(spacing: 10) {
                        if service.isStale {
                            Label("Phone disconnected. Showing the last notifications it sent.",
                                  systemImage: "exclamationmark.triangle")
                                .font(.callout)
                                .foregroundStyle(.secondary)
                                .frame(maxWidth: .infinity, alignment: .leading)
                        }
                        if !hintDismissed && service.items.contains(where: \.isRedacted) {
                            SensitiveCodesHint { hintDismissed = true }
                        }
                        ForEach(service.items) { notification in
                            NotificationCard(notification: notification,
                                             icon: service.icon(for: notification),
                                             interactive: connection.state.isConnected)
                        }
                    }
                    .padding(20)
                    .animation(.snappy, value: service.items.map(\.key))
                }
            }
        }
        .navigationTitle("Notifications")
        .navigationSubtitle(service.items.isEmpty ? "" : "\(service.items.count) on your phone")
        .sheet(isPresented: $choosingApps) { NotificationAppsSheet() }
        .toolbar {
            ToolbarItem {
                Button {
                    choosingApps = true
                } label: {
                    Label("Apps", systemImage: "line.3.horizontal.decrease.circle")
                }
                .help("Choose which apps show on the Mac")
            }
            ToolbarItem {
                Toggle(isOn: $service.bannersEnabled) {
                    Label("Banners", systemImage: service.bannersEnabled ? "bell.badge" : "bell.slash")
                }
                .help("Show new phone notifications as Mac banners")
            }
            ToolbarItem {
                Button {
                    service.dismissAll()
                } label: {
                    Label("Clear All", systemImage: "xmark.circle")
                }
                .help("Dismiss all clearable notifications on the phone")
                .disabled(!connection.state.isConnected || !service.items.contains { $0.clearable })
            }
        }
        .alert("Couldn't complete that on the phone",
               isPresented: Binding(get: { service.lastError != nil }, set: { if !$0 { service.clearError() } })) {
            Button("OK") { service.clearError() }
        } message: {
            Text(service.lastError ?? "")
        }
    }

    @ViewBuilder
    private var emptyState: some View {
        if !connection.state.isConnected {
            ContentUnavailableView("Phone not connected",
                                   systemImage: "iphone.slash",
                                   description: Text("Notifications appear here when your phone is connected."))
        } else if service.accessGranted == false {
            ContentUnavailableView("Notification access is off",
                                   systemImage: "bell.slash",
                                   description: Text("On your phone, open Tellora and tap **Allow notification access**."))
        } else {
            ContentUnavailableView("No notifications",
                                   systemImage: "bell",
                                   description: Text("You're all caught up."))
        }
    }
}

private struct NotificationCard: View {
    @Environment(ConnectionManager.self) private var connection
    let notification: PhoneNotification
    let icon: NSImage?
    let interactive: Bool

    @State private var replying = false
    @State private var replyText = ""
    @State private var hovering = false
    @State private var copied = false
    @FocusState private var replyFocused: Bool

    private var service: NotificationService { connection.notifications }

    var body: some View {
        let code = notification.oneTimeCode
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .top, spacing: 12) {
                appIcon

                VStack(alignment: .leading, spacing: 3) {
                    HStack(spacing: 6) {
                        Text(notification.appName)
                            .font(.caption.weight(.medium))
                            .foregroundStyle(.secondary)
                        Text("·").foregroundStyle(.tertiary)
                        Text(notification.date, format: .relative(presentation: .numeric))
                            .font(.caption)
                            .foregroundStyle(.tertiary)
                    }
                    if !notification.title.isEmpty {
                        Text(notification.title)
                            .font(.headline)
                    }
                    if !notification.text.isEmpty {
                        Text(notification.text)
                            .font(.body)
                            .foregroundStyle(.secondary)
                            .textSelection(.enabled)
                            .lineLimit(8)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)

                if notification.clearable && interactive {
                    Button {
                        service.dismiss(notification)
                    } label: {
                        Image(systemName: "xmark")
                            .font(.caption.weight(.semibold))
                            .frame(width: 22, height: 22)
                    }
                    .buttonStyle(.borderless)
                    .opacity(hovering ? 1 : 0.4)
                    .help("Dismiss on phone")
                }
            }

            if code != nil || (interactive && !notification.actions.isEmpty) {
                actionRow(code: code)
            }

            if replying {
                HStack(spacing: 8) {
                    TextField("Reply", text: $replyText, axis: .vertical)
                        .textFieldStyle(.roundedBorder)
                        .lineLimit(1...4)
                        .focused($replyFocused)
                        .onSubmit(sendReply)
                    Button("Send", action: sendReply)
                        .buttonStyle(.borderedProminent)
                        .disabled(replyText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    Button("Cancel") { replying = false; replyText = "" }
                }
                .padding(.leading, 48)
            }
        }
        .padding(14)
        .background(.quaternary.opacity(hovering ? 0.55 : 0.4), in: RoundedRectangle(cornerRadius: 12))
        .onHover { hovering = $0 }
        .contextMenu {
            if let code {
                Button("Copy Code \(code)") { service.copyCode(code) }
            }
            Button("Mute \(notification.appName) on the Mac") {
                service.setMuted(notification.packageName, true)
            }
            if notification.clearable && interactive {
                Button("Dismiss on Phone") { service.dismiss(notification) }
            }
        }
    }

    private var appIcon: some View {
        Group {
            if let icon {
                Image(nsImage: icon)
                    .resizable()
                    .interpolation(.high)
            } else {
                Image(systemName: "app.badge")
                    .font(.title2)
                    .foregroundStyle(.secondary)
            }
        }
        .frame(width: 36, height: 36)
        .clipShape(RoundedRectangle(cornerRadius: 8))
    }

    /// Copy Code works offline (the code is in the text); the phone's own
    /// actions need the phone connected.
    private func actionRow(code: String?) -> some View {
        HStack(spacing: 8) {
            if let code {
                Button {
                    service.copyCode(code)
                    copied = true
                } label: {
                    Label(copied ? "Copied" : "Copy \(code)", systemImage: copied ? "checkmark" : "doc.on.doc")
                }
                .help("Copy the code to the Mac's clipboard")
                .task(id: copied) {
                    guard copied else { return }
                    try? await Task.sleep(for: .seconds(2))
                    copied = false
                }
            }
            if interactive {
                if notification.replyAction != nil && !replying {
                    Button {
                        replying = true
                        replyFocused = true
                    } label: {
                        Label("Reply", systemImage: "arrowshape.turn.up.left")
                    }
                }
                ForEach(notification.buttonActions) { action in
                    Button(action.title) { service.perform(action, on: notification) }
                }
            }
        }
        .controlSize(.small)
        .padding(.leading, 48)
    }

    private func sendReply() {
        service.reply(replyText, to: notification)
        replyText = ""
        replying = false
    }
}

/// Shown when Android hides a notification's text ("Sensitive notification
/// content hidden"). Android 15 and newer hide one-time codes from apps that
/// read notifications; an app op, set once over USB, lets Tellora see them.
private struct SensitiveCodesHint: View {
    static let command = "adb shell appops set com.tellora.android RECEIVE_SENSITIVE_NOTIFICATIONS allow"

    let dismiss: () -> Void
    @State private var copied = false

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .firstTextBaseline) {
                Label("Your phone is hiding one-time codes from Tellora", systemImage: "eye.slash")
                    .font(.headline)
                Spacer()
                Button("Don't show again", action: dismiss)
                    .buttonStyle(.link)
                    .font(.callout)
            }
            Text("Android 15 and newer hide codes from apps that read notifications, so Copy Code can't see them. To allow Tellora once: turn on USB debugging on the phone, connect it to this Mac with a cable, run this command in Terminal, then restart the phone.")
                .font(.callout)
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)
            HStack(spacing: 8) {
                Text(Self.command)
                    .font(.system(.callout, design: .monospaced))
                    .textSelection(.enabled)
                    .lineLimit(1)
                    .truncationMode(.middle)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 5)
                    .background(.quaternary, in: RoundedRectangle(cornerRadius: 6))
                Button(copied ? "Copied" : "Copy") {
                    NSPasteboard.general.clearContents()
                    NSPasteboard.general.setString(Self.command, forType: .string)
                    copied = true
                }
            }
            Text("The command needs Android's platform tools (`brew install --cask android-platform-tools`). You only do this once; updates keep it.")
                .font(.caption)
                .foregroundStyle(.tertiary)
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(.orange.opacity(0.10), in: RoundedRectangle(cornerRadius: 12))
        .overlay(RoundedRectangle(cornerRadius: 12).strokeBorder(.orange.opacity(0.35)))
    }
}
