import Foundation
import CoreGraphics

enum CloudError: Error { case invalid }

@main struct GeometryCheck {
    static func pixels(_ frame:CurrentFrame, _ size:Int, context:Bool = false, dark:Bool = false) -> Data {
        let c = CGContext(data:nil,width:size,height:size,bitsPerComponent:8,bytesPerRow:4*size,
            space:CGColorSpace(name:CGColorSpace.sRGB)!,bitmapInfo:CGImageAlphaInfo.premultipliedLast.rawValue)!
        let rect = CGRect(x:0,y:0,width:size,height:size)
        c.clear(rect)
        frame.draw(c,in:rect,context:context,dark:dark)
        return Data(bytes:c.data!,count:4*size*size)
    }
    static func checkReducedMotion() {
        let phases:[Phase] = [.idle,.record,.recognize,.local,.check,.edit,.inserted,.error]
        for size in [46,312] {
            var results = Set<Data>()
            var frame = CurrentFrame()
            for phase in phases {
                frame.state = phase
                frame.advance(dt:0.03,now:1,levels:VoiceLevels(),reduced:true)
                let still = pixels(frame,size)
                let light = pixels(frame,size,context:true)
                let dark = pixels(frame,size,context:true,dark:true)
                if phase == .idle {
                    // Android paints two 3.8%-wide strokes at +/-46.3% of the width.
                    for (image, color) in [(light,[83,50,116]),(dark,[216,184,255])] {
                        for fraction in [0.037,0.963] {
                            let index = 4*((size/2)*size + Int(Double(size)*fraction))
                            precondition(image[index+3] > 170)
                            for c in 0..<3 {
                                let actual = Int(image[index+c])*255/Int(image[index+3])
                                precondition(abs(actual-color[c]) < 4)
                            }
                        }
                    }
                } else {
                    precondition(light == still && dark == still)
                }
                if phase == .inserted {
                    let offset = ((size/2)*size + size/2)*4
                    precondition(still[offset+1] > still[offset] && still[offset+1] > still[offset+2])
                }
                for i in 1...30 {
                    let now = 1+Double(i)/30
                    let loud = VoiceLevels(volume:1,bands:Array(repeating:1,count:9),measured:now)
                    frame.advance(dt:1.0/30,now:now,levels:loud,reduced:true)
                }
                precondition(still == pixels(frame,size))
                precondition(results.insert(still).inserted)
            }
        }
        print("PASS idle Android brackets in light and dark themes, reduced motion, stable pixels and 8 distinct states at 46 and 312 points")
    }
    static func main() {
        checkReducedMotion()
        let analyzer = Spectrum(rate:24000)
        var frame = CurrentFrame()
        frame.state = .record
        var rows = 0
        var maxLevel = 0.0
        var maxRadius = 0.0
        while let line = readLine() {
            let ref = line.split(separator:" ").compactMap { Double($0) }
            precondition(ref.count == 12 + 6*72)
            let pcm = (0..<1024).map { Float(0.035*sin(2*Double.pi*ref[0]*Double($0)/24000)) }
            pcm.withUnsafeBufferPointer { input in
                analyzer.accept(input) { levels in
                    for (i,v) in ([levels.volume]+levels.bands).enumerated() {
                        maxLevel = max(maxLevel,abs(v-ref[2+i]))
                    }
                    frame.advance(dt:1.0/30,now:levels.measured+ref[1]/1000,levels:levels,reduced:false)
                    for i in 0..<432 {
                        let r = frame.radius(Double(i%72)*2 * .pi / 72, Double(i/72))
                        maxRadius = max(maxRadius,abs(r-ref[12+i]))
                    }
                    rows += 1
                }
            }
        }
        print("frames=\(rows), levels=\(rows*10), radii=\(rows*432), max errors \(maxLevel), \(maxRadius)")
        precondition(rows == 60 && maxLevel < 0.00001 && maxRadius < 0.00001)
        print("PASS Android Kotlin vs macOS Swift")
    }
}
