import AppKit
import ApplicationServices
import CoreGraphics
import Foundation

/// Converts normalized tablet pointer events into Mac clicks, drags, scrolls and zoom gestures.
/// Gesture behavior is adapted from SideScreen's MIT-licensed touch handling.
@MainActor
final class FrameTouchController {
    var onPermissionRequired: (() -> Void)?
    var onPermissionGranted: (() -> Void)?
    var reverseScrolling = false

    private enum Gesture: Equatable {
        case idle, pending, scrolling, longPressReady, dragging, twoFinger, pinching
    }

    private let eventSource = CGEventSource(stateID: .hidSystemState)
    private var gesture: Gesture = .idle
    private var startPoint = CGPoint.zero
    private var lastPoint = CGPoint.zero
    private var startTime: UInt64 = 0
    private var lastMoveTime: UInt64 = 0
    private var previousTapTime: UInt64 = 0
    private var previousTapPoint = CGPoint.zero
    private var initialPinchDistance: CGFloat = 0
    private var lastPinchDistance: CGFloat = 0
    private var twoFingerStartTime: UInt64 = 0
    private var twoFingerStartPoint = CGPoint.zero
    private var twoFingerMoved = false
    private var longPress: DispatchWorkItem?
    private var promptedForAccessibility = false

    func handle(
        x: Float,
        y: Float,
        action: Int,
        pointerCount: Int,
        x2: Float,
        y2: Float,
        displayID: CGDirectDisplayID
    ) {
        guard ensureAccessibility() else { return }
        let bounds = CGDisplayBounds(displayID)
        let first = CGPoint(
            x: bounds.origin.x + CGFloat(x.clamped01) * bounds.width,
            y: bounds.origin.y + CGFloat(y.clamped01) * bounds.height
        )
        let second = CGPoint(
            x: bounds.origin.x + CGFloat(x2.clamped01) * bounds.width,
            y: bounds.origin.y + CGFloat(y2.clamped01) * bounds.height
        )
        if pointerCount >= 2 {
            handleTwoFinger(first: first, second: second, action: action)
        } else {
            handleOneFinger(at: first, action: action)
        }
    }

    func cancel() {
        longPress?.cancel()
        longPress = nil
        if gesture == .dragging { mouseUp(at: lastPoint) }
        gesture = .idle
    }

    private func ensureAccessibility() -> Bool {
        if AXIsProcessTrusted() {
            onPermissionGranted?()
            return true
        }
        if !promptedForAccessibility {
            promptedForAccessibility = true
            let options = [kAXTrustedCheckOptionPrompt.takeUnretainedValue() as String: true] as CFDictionary
            _ = AXIsProcessTrustedWithOptions(options)
            onPermissionRequired?()
        }
        return false
    }

    private func handleOneFinger(at point: CGPoint, action: Int) {
        switch action {
        case 0: fingerDown(at: point)
        case 1: fingerMove(to: point)
        case 2: fingerUp(at: point)
        default: break
        }
    }

    private func fingerDown(at point: CGPoint) {
        longPress?.cancel()
        startPoint = point
        lastPoint = point
        startTime = DispatchTime.now().uptimeNanoseconds
        lastMoveTime = startTime
        gesture = .pending
        postMouse(.mouseMoved, at: point)

        let work = DispatchWorkItem { [weak self] in
            guard let self, self.gesture == .pending else { return }
            self.gesture = .longPressReady
        }
        longPress = work
        DispatchQueue.main.asyncAfter(deadline: .now() + .milliseconds(500), execute: work)
    }

    private func fingerMove(to point: CGPoint) {
        let now = DispatchTime.now().uptimeNanoseconds
        guard now - lastMoveTime >= 8_000_000 else { return }
        let delta = CGPoint(x: point.x - lastPoint.x, y: point.y - lastPoint.y)
        let distance = hypot(point.x - startPoint.x, point.y - startPoint.y)

        switch gesture {
        case .pending:
            if distance > 15 {
                longPress?.cancel()
                gesture = .scrolling
                scroll(dx: delta.x * 1.2, dy: delta.y * 1.2, at: point)
            }
        case .longPressReady:
            if distance > 15 {
                gesture = .dragging
                mouseDown(at: startPoint)
                mouseDragged(to: point)
            }
        case .scrolling:
            scroll(dx: delta.x * 1.2, dy: delta.y * 1.2, at: point)
        case .dragging:
            mouseDragged(to: point)
        default:
            break
        }
        lastPoint = point
        lastMoveTime = now
    }

    private func fingerUp(at point: CGPoint) {
        longPress?.cancel()
        longPress = nil
        let now = DispatchTime.now().uptimeNanoseconds
        let elapsed = now - startTime
        let distance = hypot(point.x - startPoint.x, point.y - startPoint.y)
        switch gesture {
        case .pending:
            if distance < 15 && elapsed < 250_000_000 {
                let sinceTap = now - previousTapTime
                let tapDistance = hypot(point.x - previousTapPoint.x, point.y - previousTapPoint.y)
                if sinceTap < 400_000_000 && tapDistance < 20 {
                    click(at: point, count: 2)
                    previousTapTime = 0
                } else {
                    click(at: point, count: 1)
                    previousTapTime = now
                    previousTapPoint = point
                }
            }
        case .longPressReady:
            rightClick(at: point)
        case .dragging:
            mouseUp(at: point)
        default:
            break
        }
        gesture = .idle
    }

    private func handleTwoFinger(first: CGPoint, second: CGPoint, action: Int) {
        let distance = hypot(second.x - first.x, second.y - first.y)
        let midpoint = CGPoint(x: (first.x + second.x) / 2, y: (first.y + second.y) / 2)
        switch action {
        case 0:
            longPress?.cancel()
            gesture = .twoFinger
            initialPinchDistance = distance
            lastPinchDistance = distance
            twoFingerStartTime = DispatchTime.now().uptimeNanoseconds
            twoFingerStartPoint = midpoint
            twoFingerMoved = false
            lastPoint = midpoint
        case 1:
            let pinchChange = abs(distance - initialPinchDistance)
            let moveDistance = hypot(midpoint.x - lastPoint.x, midpoint.y - lastPoint.y)
            if gesture != .twoFinger && gesture != .pinching {
                if pinchChange > 20 { gesture = .pinching }
                else if moveDistance > 15 { gesture = .twoFinger }
            }
            if gesture == .twoFinger {
                scroll(dx: (midpoint.x - lastPoint.x) * 1.2, dy: (midpoint.y - lastPoint.y) * 1.2, at: midpoint)
            } else if gesture == .pinching {
                let amount = Int32((distance - lastPinchDistance) * 0.5)
                if amount != 0 { zoom(delta: amount, at: midpoint) }
                lastPinchDistance = distance
            }
            if pinchChange > 20 || hypot(midpoint.x - twoFingerStartPoint.x, midpoint.y - twoFingerStartPoint.y) > 15 {
                twoFingerMoved = true
            }
            lastPoint = midpoint
        case 2:
            let elapsed = DispatchTime.now().uptimeNanoseconds - twoFingerStartTime
            if !twoFingerMoved && elapsed < 300_000_000 {
                rightClick(at: midpoint)
            }
            gesture = .idle
            startPoint = .zero
            lastPoint = .zero
            twoFingerStartPoint = .zero
            twoFingerMoved = false
        default:
            break
        }
    }

    private func click(at point: CGPoint, count: Int64) {
        guard let down = CGEvent(mouseEventSource: eventSource, mouseType: .leftMouseDown, mouseCursorPosition: point, mouseButton: .left),
              let up = CGEvent(mouseEventSource: eventSource, mouseType: .leftMouseUp, mouseCursorPosition: point, mouseButton: .left) else { return }
        down.setIntegerValueField(.mouseEventClickState, value: count)
        up.setIntegerValueField(.mouseEventClickState, value: count)
        down.post(tap: .cghidEventTap)
        up.post(tap: .cghidEventTap)
    }

    private func rightClick(at point: CGPoint) {
        postMouse(.rightMouseDown, at: point, button: .right)
        postMouse(.rightMouseUp, at: point, button: .right)
    }

    private func mouseDown(at point: CGPoint) { postMouse(.leftMouseDown, at: point) }
    private func mouseUp(at point: CGPoint) { postMouse(.leftMouseUp, at: point) }
    private func mouseDragged(to point: CGPoint) { postMouse(.leftMouseDragged, at: point) }

    private func postMouse(_ type: CGEventType, at point: CGPoint, button: CGMouseButton = .left) {
        CGEvent(mouseEventSource: eventSource, mouseType: type, mouseCursorPosition: point, mouseButton: button)?.post(tap: .cghidEventTap)
    }

    private func scroll(dx: CGFloat, dy: CGFloat, at point: CGPoint) {
        let direction: CGFloat = reverseScrolling ? -1 : 1
        guard let event = CGEvent(scrollWheelEvent2Source: eventSource, units: .pixel, wheelCount: 2, wheel1: Int32(dy * direction), wheel2: Int32(dx * direction), wheel3: 0) else { return }
        event.location = point
        event.post(tap: .cghidEventTap)
    }

    private func zoom(delta: Int32, at point: CGPoint) {
        guard let event = CGEvent(scrollWheelEvent2Source: eventSource, units: .pixel, wheelCount: 1, wheel1: delta, wheel2: 0, wheel3: 0) else { return }
        event.location = point
        event.flags = .maskCommand
        event.post(tap: .cghidEventTap)
    }
}

private extension Float {
    var clamped01: Float { min(1, max(0, self)) }
}
