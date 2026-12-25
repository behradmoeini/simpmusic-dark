/*
 * SimpMusic - https://github.com/maxrave-dev/SimpMusic
 * Copyright (C) 2023-present maxrave-dev and contributors
 *
 * Licensed under the GNU General Public License v3.0 with additional terms
 * under section 7 (see the LICENSE file). In short:
 * - Do not use this code in closed-source or non-GPL software. Any software
 *   that includes it and is distributed must be released, with its full
 *   source code, under the GPL v3.
 * - Keep this notice intact and show "Based on SimpMusic by maxrave-dev"
 *   in the app's About or Credits screen.
 * - Give modified versions a different name, application ID and icon, and do
 *   not use the SimpMusic name or logo.
 * - Do not use this code to train, fine-tune or evaluate AI models.
 *
 * Violations will be reported, including DMCA takedown notices to the
 * hosting service or app store.
 */

import XCTest

/// Follows a steps file against Listen in the simulator and writes what it saw next to it.
///
/// The file and the output folder are paths on the Mac that runs the simulator; they arrive as
/// STEPS_FILE and OUT_DIR (TEST_RUNNER_STEPS_FILE and TEST_RUNNER_OUT_DIR on xcodebuild's side).
/// The steps are listed at the top of run.sh. A step that fails is noted and the run goes on.
final class DriverTests: XCTestCase {
    private let app = XCUIApplication(bundleIdentifier: "io.github.behradmoeini.listen")
    private let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")
    private var out = URL(fileURLWithPath: NSTemporaryDirectory())
    private var log: FileHandle?

    override func setUp() {
        continueAfterFailure = true
    }

    func testSteps() throws {
        let environment = ProcessInfo.processInfo.environment
        let stepsPath = try XCTUnwrap(environment["STEPS_FILE"], "STEPS_FILE is not set")
        out = URL(fileURLWithPath: try XCTUnwrap(environment["OUT_DIR"], "OUT_DIR is not set"))
        try FileManager.default.createDirectory(at: out, withIntermediateDirectories: true)
        let logFile = out.appendingPathComponent("driver.log")
        FileManager.default.createFile(atPath: logFile.path, contents: nil)
        log = try FileHandle(forWritingTo: logFile)

        let steps = try String(contentsOfFile: stepsPath, encoding: .utf8)
        if environment["ATTACH"] == "1" {
            app.activate()
            note("joined the running app, state \(app.state.rawValue)")
        } else {
            app.launch()
            note("launched, state \(app.state.rawValue)")
        }
        for raw in steps.components(separatedBy: .newlines) {
            let line = (raw.components(separatedBy: "#").first ?? "").trimmingCharacters(in: .whitespaces)
            if line.isEmpty { continue }
            let parts = line.split(separator: " ", maxSplits: 1).map(String.init)
            let rest = parts.count > 1 ? parts[1] : ""
            note("> \(line)")
            run(parts[0], rest)
        }
        let running = app.state == .runningForeground || app.state == .runningBackground
        note(running ? "end: app is running" : "end: APP IS NOT RUNNING (state \(app.state.rawValue))")
    }

    private func run(_ command: String, _ rest: String) {
        let numbers = rest.split(separator: " ").compactMap { Double($0) }
        switch command {
        case "wait":
            Thread.sleep(forTimeInterval: numbers.first ?? 1)
        case "shot":
            let image = XCUIScreen.main.screenshot().pngRepresentation
            write(image, "\(rest).png")
        case "tree":
            write(Data(app.debugDescription.utf8), "\(rest).txt")
        case "labels":
            // Every label on screen with the middle of its frame: what "tap" needs.
            var lines: [String] = []
            for element in app.descendants(matching: .any).allElementsBoundByIndex where !element.label.isEmpty {
                let frame = element.frame
                lines.append("\(Int(frame.midX)),\(Int(frame.midY)) \(Int(frame.width))x\(Int(frame.height)) [\(element.elementType.rawValue)] \(element.label)")
            }
            write(Data(lines.joined(separator: "\n").utf8), "\(rest).txt")
        case "tap":
            guard numbers.count == 2 else { return note("  needs x y") }
            point(numbers[0], numbers[1]).tap()
        case "hold":
            guard numbers.count == 3 else { return note("  needs x y seconds") }
            point(numbers[0], numbers[1]).press(forDuration: numbers[2])
        case "swipe":
            guard numbers.count == 4 else { return note("  needs x1 y1 x2 y2") }
            point(numbers[0], numbers[1]).press(forDuration: 0.05, thenDragTo: point(numbers[2], numbers[3]))
        case "taptext":
            tapLabel(rest, exact: true)
        case "tapcontains":
            tapLabel(rest, exact: false)
        case "text":
            type(rest)
        case "enter":
            type("\n")
        case "home":
            XCUIDevice.shared.press(.home)
        case "launch":
            app.launch()
        case "activate":
            app.activate()
        case "stop":
            app.terminate()
        case "skiptips":
            // The first-run tips cover the whole screen, one after another; a tap anywhere moves on.
            for _ in 0..<15 {
                let window = app.windows.firstMatch.frame
                let cover = app.buttons.allElementsBoundByIndex.first {
                    $0.frame.width >= window.width - 1 && $0.frame.height >= window.height - 1
                }
                // The full player is also one screen-wide button ("Close sheet"); it is not a tip.
                guard let tip = cover, tip.label.contains(","), tip.label != "Close sheet" else { break }
                note("  tip: \(tip.label.prefix(70))")
                point(Double(window.midX), Double(window.height) * 0.75).tap()
                Thread.sleep(forTimeInterval: 1)
            }
        case "closeplayer":
            let close = app.buttons["Close player"]
            if close.waitForExistence(timeout: 2) {
                close.tap()
                note("  closed the player")
            } else {
                note("  the player was not open")
            }
        case "alive":
            note("  state \(app.state.rawValue) (4 = on screen, 3 = in the background, 1 = not running)")
        default:
            note("  unknown step")
        }
    }

    /// Taps the first element with this label, in the app or in a system prompt over it.
    private func tapLabel(_ label: String, exact: Bool) {
        let predicate = exact
            ? NSPredicate(format: "label == %@", label)
            : NSPredicate(format: "label CONTAINS[c] %@", label)
        for owner in [app, springboard] {
            let matches = owner.descendants(matching: .any).matching(predicate)
            let found = matches.firstMatch
            if found.waitForExistence(timeout: 2) {
                let hittable = matches.allElementsBoundByIndex.first { $0.isHittable } ?? found
                let frame = hittable.frame
                note("  found at \(Int(frame.midX)),\(Int(frame.midY))")
                owner.coordinate(withNormalizedOffset: .zero)
                    .withOffset(CGVector(dx: frame.midX, dy: frame.midY)).tap()
                return
            }
        }
        note("  NOT FOUND: \(label)")
    }

    /// Typing with no keyboard up ends the whole test, so it is only tried when one is showing.
    private func type(_ text: String) {
        guard app.keyboards.firstMatch.waitForExistence(timeout: 3) else {
            return note("  NO KEYBOARD: nothing has focus")
        }
        app.typeText(text)
    }

    private func point(_ x: Double, _ y: Double) -> XCUICoordinate {
        app.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: x, dy: y))
    }

    private func write(_ data: Data, _ name: String) {
        do {
            try data.write(to: out.appendingPathComponent(name))
        } catch {
            note("  could not write \(name): \(error.localizedDescription)")
        }
    }

    private func note(_ text: String) {
        let formatter = DateFormatter()
        formatter.dateFormat = "HH:mm:ss"
        let line = "\(formatter.string(from: Date())) \(text)\n"
        log?.write(Data(line.utf8))
        print(line, terminator: "")
    }
}
