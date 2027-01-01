import SwiftUI

/// A round watch with its band, drawn to fill a square.
struct WatchGlyph: Shape {
    func path(in rect: CGRect) -> Path {
        let side = min(rect.width, rect.height)
        let center = CGPoint(x: rect.midX, y: rect.midY)
        func box(_ width: CGFloat, _ height: CGFloat) -> CGRect {
            CGRect(x: center.x - width * side / 2, y: center.y - height * side / 2,
                   width: width * side, height: height * side)
        }
        let band = Path(roundedRect: box(0.40, 1), cornerRadius: side * 0.1)
        let body = Path(ellipseIn: box(0.72, 0.72))
        let gap = Path(ellipseIn: box(0.82, 0.82))
        let face = Path(ellipseIn: box(0.54, 0.54))
        return band.subtracting(gap).union(body.subtracting(face))
    }
}

/// The battery as a ring around the watch, like the system's Batteries widget.
struct BatteryRing: View {
    let battery: Int?
    let isCharging: Bool
    var lineWidth: CGFloat = 8

    var color: Color {
        guard let battery else { return .secondary }
        return battery <= 20 && !isCharging ? .red : .green
    }

    var body: some View {
        GeometryReader { geometry in
            let side = min(geometry.size.width, geometry.size.height)
            ZStack {
                Circle()
                    .stroke(.primary.opacity(0.12), lineWidth: lineWidth)
                Circle()
                    .trim(from: 0, to: CGFloat(battery ?? 0) / 100)
                    .stroke(color, style: StrokeStyle(lineWidth: lineWidth, lineCap: .round))
                    .rotationEffect(.degrees(-90))
                    .widgetAccentableIfAvailable()
                WatchGlyph()
                    .fill(.primary)
                    .frame(width: side * 0.42, height: side * 0.42)
            }
            .padding(lineWidth / 2)
            .overlay(alignment: .top) {
                if isCharging {
                    Image(systemName: "bolt.fill")
                        .font(.system(size: lineWidth * 1.7, weight: .bold))
                        .foregroundStyle(color)
                        .padding(.horizontal, lineWidth * 0.35)
                        .background(Circle().fill(.background).scaleEffect(1.1))
                        .offset(y: -lineWidth * 0.45)
                }
            }
            .frame(width: geometry.size.width, height: geometry.size.height)
        }
        .aspectRatio(1, contentMode: .fit)
        .accessibilityElement()
        .accessibilityLabel("Watch battery")
        .accessibilityValue(battery.map { "\($0) percent\(isCharging ? ", charging" : "")" } ?? "Unknown")
    }
}

extension Color {
    /// The move ring of the Fitness app, also on the watch.
    static let move = Color(red: 1, green: 0.216, blue: 0.373)
    /// The other two rings. Darker on white, where the real ones can't be read.
    static let exercise = ring(dark: (0.65, 0.96, 0.1), light: (0.3, 0.68, 0.05))
    static let stand = ring(dark: (0.1, 0.9, 0.93), light: (0, 0.64, 0.72))

    private static func ring(dark: (CGFloat, CGFloat, CGFloat), light: (CGFloat, CGFloat, CGFloat)) -> Color {
        Color(UIColor {
            let (red, green, blue) = $0.userInterfaceStyle == .dark ? dark : light
            return UIColor(red: red, green: green, blue: blue, alpha: 1)
        })
    }
}

/// How much of something is done, with room for a symbol inside.
struct ProgressRing<Center: View>: View {
    let progress: Double
    var color: Color = .move
    var lineWidth: CGFloat = 8
    @ViewBuilder let center: Center

    var body: some View {
        ZStack {
            Circle().stroke(color.opacity(0.22), lineWidth: lineWidth)
            Circle()
                .trim(from: 0, to: min(max(progress, 0), 1))
                .stroke(color, style: StrokeStyle(lineWidth: lineWidth, lineCap: .round))
                .rotationEffect(.degrees(-90))
                .widgetAccentableIfAvailable()
            center
        }
        .padding(lineWidth / 2)
        .aspectRatio(1, contentMode: .fit)
        .accessibilityHidden(true)
    }
}
