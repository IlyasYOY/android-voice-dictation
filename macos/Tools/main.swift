import AppKit

let folder = URL(fileURLWithPath: CommandLine.arguments[1])
func length(_ n: Int) -> Data {
    var big = UInt32(n).bigEndian
    return withUnsafeBytes(of: &big) { Data($0) }
}
var icons = Data()
let types = [16:["icp4","ic11"],32:["icp5","ic12"],128:["ic07","ic13"],256:["ic08","ic14"],512:["ic09","ic10"]]
for points in [16,32,128,256,512] {
    for scale in [1,2] {
        let n = points * scale
        let image = NSBitmapImageRep(bitmapDataPlanes: nil, pixelsWide: n, pixelsHigh: n, bitsPerSample: 8,
            samplesPerPixel: 4, hasAlpha: true, isPlanar: false, colorSpaceName: .deviceRGB, bytesPerRow: 0, bitsPerPixel: 0)!
        let c = NSGraphicsContext(bitmapImageRep: image)!.cgContext
        let unit = CGFloat(n) / 128
        c.translateBy(x: 12*unit, y: 116*unit)
        c.scaleBy(x: unit, y: -unit)
        c.setFillColor(CGColor(red: 0.961, green: 0.945, blue: 0.98, alpha: 1))
        c.addPath(CGPath(roundedRect: CGRect(x: 0, y: 0, width: 104, height: 104), cornerWidth: 24, cornerHeight: 24, transform: nil))
        c.fillPath()
        SoftCurrent.paint(c, size: 104)
        let suffix = scale == 1 ? "" : "@2x"
        let png = image.representation(using:.png,properties:[:])!
        icons += Data(types[points]![scale-1].utf8) + length(8+png.count) + png
        try png.write(to: folder.appendingPathComponent("icon_\(points)x\(points)\(suffix).png"))
    }
}

try (Data("icns".utf8) + length(icons.count+8) + icons).write(to:URL(fileURLWithPath:CommandLine.arguments[2]))
