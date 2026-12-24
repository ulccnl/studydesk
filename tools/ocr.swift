// 截图取字：macOS 自带 Vision OCR，输出每行的像素框 + 中心点（可直接喂 `adb shell input tap`）。
// 用法: swift tools/ocr.swift shot.png
// 输出: x0,y0-x1,y1 center=cx,cy | 文字     （x/y 按图片像素：除以 devicePixelRatio 得 CSS px）
import Foundation
import Vision
import AppKit

let path = CommandLine.arguments[1]
guard let img = NSImage(contentsOfFile: path), let cg = img.cgImage(forProposedRect: nil, context: nil, hints: nil) else { exit(1) }
let W = Double(cg.width), H = Double(cg.height)
let req = VNRecognizeTextRequest { req, err in
    guard let obs = req.results as? [VNRecognizedTextObservation] else { return }
    for o in obs {
        if let t = o.topCandidates(1).first {
            let b = o.boundingBox
            let x0 = Int(b.minX * W), x1 = Int((b.minX + b.width) * W)
            let y0 = Int((1 - (b.minY + b.height)) * H), y1 = Int((1 - b.minY) * H)
            print("\(x0),\(y0)-\(x1),\(y1) center=\( (x0+x1)/2 ),\((y0+y1)/2) | \(t.string)")
        }
    }
}
req.recognitionLanguages = ["zh-Hans", "en-US"]
req.recognitionLevel = .accurate
try? VNImageRequestHandler(cgImage: cg, options: [:]).perform([req])
