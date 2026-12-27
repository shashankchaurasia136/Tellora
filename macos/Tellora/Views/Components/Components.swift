import SwiftUI

extension ConnectionState {
    var tint: Color {
        switch self {
        case .connected: .green
        case .starting, .waitingForPhone, .handshaking: .orange
        case .failed: .red
        case .idle: .secondary
        }
    }
}

/// A small status dot that pulses while a connection attempt is in progress.
struct ConnectionDot: View {
    let state: ConnectionState

    var body: some View {
        Circle()
            .fill(state.tint)
            .frame(width: 8, height: 8)
            .opacity(state.isInProgress ? 0.6 : 1)
            .animation(state.isInProgress ? .easeInOut(duration: 0.8).repeatForever() : .default,
                       value: state.isInProgress)
    }
}

struct PlaceholderView: View {
    let title: String
    let subtitle: String
    let icon: String

    var body: some View {
        ContentUnavailableView {
            Label(title, systemImage: icon)
        } description: {
            Text(subtitle)
        }
        .navigationTitle(title)
    }
}

// MARK: - Liquid Glass

/// Cards and buttons use Liquid Glass on macOS 26 and newer. Older systems keep
/// the flat, lightly filled look the app had before.
extension View {
    @ViewBuilder
    func glassCard(cornerRadius: CGFloat = 14, tint: Color? = nil, highlighted: Bool = false) -> some View {
        let shape = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
        if #available(macOS 26, *) {
            let base = tint.map { Glass.regular.tint($0.opacity(0.18)) } ?? .regular
            self
                .glassEffect(highlighted ? base.tint((tint ?? .accentColor).opacity(0.12)) : base, in: shape)
                .animation(.easeOut(duration: 0.15), value: highlighted)
        } else if let tint {
            self.background(tint.opacity(0.1), in: shape)
        } else {
            self.background(.quaternary.opacity(highlighted ? 0.6 : 0.4), in: shape)
        }
    }

    /// Glass for a primary action (filled with the accent colour), else bordered prominent.
    @ViewBuilder
    func prominentActionStyle() -> some View {
        if #available(macOS 26, *) {
            self.buttonStyle(.glassProminent)
        } else {
            self.buttonStyle(.borderedProminent)
        }
    }

    /// Glass for a secondary action, else bordered.
    @ViewBuilder
    func actionStyle() -> some View {
        if #available(macOS 26, *) {
            self.buttonStyle(.glass)
        } else {
            self.buttonStyle(.bordered)
        }
    }
}

/// A soft colour wash behind each page, so the glass has something to refract.
struct GlassBackdrop: View {
    var body: some View {
        ZStack {
            Color(nsColor: .windowBackgroundColor)
            LinearGradient(colors: [Color.accentColor.opacity(0.10), .clear, Color.purple.opacity(0.07)],
                           startPoint: .topLeading, endPoint: .bottomTrailing)
        }
        .ignoresSafeArea()
    }
}
