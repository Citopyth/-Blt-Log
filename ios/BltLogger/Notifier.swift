import BltCore
import UserNotifications

/// Local notifications for trap hits, with "Vertrauen"/"Blockieren" buttons.
final class Notifier: NSObject, UNUserNotificationCenterDelegate {
    static let shared = Notifier()

    private static let category = "TRAP_HIT"
    private static let actionTrust = "TRUST"
    private static let actionBlock = "BLOCK"

    func setUp() {
        let center = UNUserNotificationCenter.current()
        center.delegate = self
        let trust = UNNotificationAction(identifier: Self.actionTrust, title: "Vertrauen")
        let block = UNNotificationAction(identifier: Self.actionBlock, title: "Blockieren", options: [.destructive])
        center.setNotificationCategories([
            UNNotificationCategory(identifier: Self.category, actions: [trust, block], intentIdentifiers: []),
        ])
        center.requestAuthorization(options: [.alert, .sound, .badge]) { _, _ in }
    }

    func alert(level: AlertLevel, title: String, body: String, deviceId: String) {
        guard level >= .warn else { return }
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = body
        content.sound = .default
        content.categoryIdentifier = Self.category
        content.userInfo = ["deviceId": deviceId]
        // One notification per device: a new visit replaces the previous one.
        let request = UNNotificationRequest(identifier: "trap-\(deviceId)", content: content, trigger: nil)
        UNUserNotificationCenter.current().add(request)
    }

    // Show banners while the app is open, too.
    func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent notification: UNNotification,
                                withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void) {
        completionHandler([.banner, .sound, .list])
    }

    func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse,
                                withCompletionHandler completionHandler: @escaping () -> Void) {
        let deviceId = response.notification.request.content.userInfo["deviceId"] as? String
        let trust: Trust? = switch response.actionIdentifier {
        case Self.actionTrust: .trusted
        case Self.actionBlock: .blocked
        default: nil
        }
        if let deviceId, let trust {
            Task { @MainActor in LogStore.shared.setTrust(deviceId, trust) }
        }
        completionHandler()
    }
}
