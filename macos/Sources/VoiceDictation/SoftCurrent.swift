import AppKit

// Same 108-point curves as Android's ic_launcher.xml, drawn in a flipped space.
enum SoftCurrent {
    static func paint(_ c: CGContext, size: CGFloat, tint: NSColor? = nil, energy: CGFloat = 0, phase: CGFloat = 0, template: Bool = false) {
        c.saveGState()
        defer { c.restoreGState() }
        c.scaleBy(x: size / 108, y: size / 108)
        func layer(_ color: NSColor, _ x: CGFloat, _ y: CGFloat, _ segments: [[CGFloat]]) {
            c.beginPath()
            c.move(to: CGPoint(x: x, y: y))
            for s in segments {
                c.addCurve(to: CGPoint(x:s[4], y:s[5]), control1: CGPoint(x:s[0], y:s[1]), control2: CGPoint(x:s[2], y:s[3]))
            }
            c.closePath()
            c.setFillColor(color.cgColor)
            c.fillPath()
        }
        let pulse = 1 + energy * 0.065
        c.translateBy(x: 54 * (1-pulse), y: 54 * (1-pulse))
        c.scaleBy(x: pulse, y: pulse)
        layer(template ? .black : tint?.withAlphaComponent(0.55) ?? NSColor(srgbRed: 175/255, green: 150/255, blue: 211/255, alpha: 1),21,30,
              [[35,11,51,24,70,17],[90,15,95,40,89,59],[97,79,73,96,54,89],[32,98,12,76,18,56],[11,43,15,36,21,30]])
        if template {
            // At menu-bar size the three thin strokes merge. Cut one wave out of the silhouette.
            c.setBlendMode(.clear)
            c.setLineCap(.round)
            c.setLineWidth(8)
            c.move(to:CGPoint(x:29,y:56))
            c.addCurve(to:CGPoint(x:79,y:54),control1:CGPoint(x:49,y:82),control2:CGPoint(x:54,y:26))
            c.strokePath()
            return
        }
        layer(tint?.blended(withFraction: 0.77, of: .white) ?? NSColor(srgbRed: 221/255, green: 210/255, blue: 237/255, alpha: 1),26,34,
              [[39,23,52,27,68,25],[83,24,87,43,82,58],[86,75,69,85,54,82],[37,88,23,72,25,56],[20,44,22,39,26,34]])
        c.setStrokeColor((tint ?? NSColor(srgbRed: 120/255, green: 86/255, blue: 177/255, alpha: 1)).cgColor)
        c.setLineCap(.round)
        c.setLineWidth(size < 70 ? 2.4 : 1.6)
        for (i,s) in ([[58,44,61,49,38,59,44,69,49,73,59],[54,44,65,49,43,59,42,68,40,72,56],
                       [62,43,58,49,39,60,48,69,59,73,64]] as [[CGFloat]]).enumerated() {
            let d = energy * 12 * sin(phase + CGFloat(i))
            c.move(to: CGPoint(x: 31, y: s[0]))
            c.addCurve(to: CGPoint(x:s[5],y:s[6]+d),control1: CGPoint(x:s[1],y:s[2]-d),control2: CGPoint(x:s[3],y:s[4]+d))
            c.addCurve(to: CGPoint(x:79,y:s[0]),control1: CGPoint(x:s[7],y:s[8]+d),control2: CGPoint(x:s[9],y:s[10]-d))
            c.strokePath()
        }
    }
}
