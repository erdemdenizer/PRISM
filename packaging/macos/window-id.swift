// Prints the window numbers (CGWindowID) of the on-screen windows one process owns, one per line,
// with their size: "<number> <width>x<height>". Used by verify-image.sh to see that PRISM really
// put a window on the screen. Only the owner PID, the number, the layer and the size are read; no
// window of another application is named, and nothing is captured.
//
//   swift window-id.swift <pid>
import CoreGraphics
import Foundation

guard CommandLine.arguments.count == 2, let pid = Int32(CommandLine.arguments[1]) else {
    FileHandle.standardError.write("usage: swift window-id.swift <pid>\n".data(using: .utf8)!)
    exit(2)
}
let options: CGWindowListOption = [.optionOnScreenOnly, .excludeDesktopElements]
guard let list = CGWindowListCopyWindowInfo(options, kCGNullWindowID) as? [[String: Any]] else { exit(1) }
for window in list {
    guard let owner = window[kCGWindowOwnerPID as String] as? Int32, owner == pid,
          let number = window[kCGWindowNumber as String] as? Int,
          let layer = window[kCGWindowLayer as String] as? Int, layer == 0,
          let bounds = window[kCGWindowBounds as String] as? [String: Any],
          let width = bounds["Width"] as? Double, let height = bounds["Height"] as? Double,
          width > 200, height > 150 else { continue }
    print("\(number) \(Int(width))x\(Int(height))")
}
