import XCTest

/** One visit from pairing to deleting, against the real gateway with a scripted model. The steps need each other. */
@MainActor
final class AppTests: XCTestCase {
    private let app = XCUIApplication()

    override func setUp() async throws { continueAfterFailure = false }

    func testVisit() throws {
        let code = try XCTUnwrap(ProcessInfo.processInfo.environment["ODINSEYE_CODE"], "Run it with stand_in.py")
        start("es")
        see(app.staticTexts["Vincular con tu servidor"])
        picture("01-pairing-es")
        start("en")
        type("127.0.0.1", into: app.textFields["Address"])
        type(code, into: app.textFields["Code"])
        app.buttons["Pair"].tap()
        see(app.staticTexts["The server does not answer. Check the address, and that Tailscale is on."], 40)
        type("http://127.0.0.1:8795", into: app.textFields["Address"], isNew: true)
        app.buttons["Pair"].tap()
        see(app.staticTexts["What can I do for you?"])
        picture("02-empty")

        write("How is the disk?")
        see(app.staticTexts["Bash: df -h"])
        picture("03-approval")
        app.buttons["Allow"].tap()
        let yes = app.buttons.containing(NSPredicate(format: "label BEGINSWITH 'Yes, every Monday'")).firstMatch
        see(yes)
        see(app.staticTexts["Nothing needs cleaning"])
        picture("04-answer")
        yes.tap()
        see(app.staticTexts["You said: Yes, every Monday"])

        write("Make a page")
        let page = app.buttons.containing(NSPredicate(format: "label CONTAINS 'Here is the page'")).firstMatch
        see(page)
        page.tap()
        see(app.webViews.staticTexts["Script works alone"])
        picture("05-page")
        app.buttons["Close"].tap()

        write("A long one")
        see(app.buttons["Stop"])
        XCUIDevice.shared.press(.home)
        Thread.sleep(forTimeInterval: 2)
        start("en")  // As if the system had closed the app.
        see(app.staticTexts["You said: A long one"], 30)

        app.buttons["Chats"].tap()
        app.buttons["Accounts and models"].tap()
        picture("06-accounts")
        type("key", into: app.secureTextFields["API key"])
        app.buttons["Add"].tap()
        gone(app.navigationBars["Accounts and models"])
        app.buttons["New chat"].tap()
        write("Hello")
        see(app.staticTexts["DeepSeek answers"])
        picture("07-deepseek")

        app.buttons["Chats"].tap()
        app.buttons["Accounts and models"].tap()
        app.buttons["Sign in to Claude"].tap()
        see(app.buttons["Open Claude's page"])
        picture("08-sign-in")
        type("right", into: app.textFields["Code"])
        app.buttons["Finish"].tap()
        see(app.staticTexts["Signed in"])

        app.buttons["Chats"].tap()
        let chat = app.buttons["Hello"]
        see(chat)
        picture("09-chats")
        chat.swipeLeft()
        app.buttons["Delete"].firstMatch.tap()
        see(app.staticTexts["Delete this chat?"])
        app.buttons.matching(identifier: "Delete").allElementsBoundByIndex.last!.tap()
        gone(chat)
        app.buttons["Close"].tap()

        gone(app.navigationBars["Chats"])
        // A plain tap() fails on a Menu, because it first tries to scroll to it.
        app.buttons["Attach a photo or file"].coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
        see(app.buttons["Photo"])
        app.buttons["Photo"].tap()
        let photo = app.images.matching(NSPredicate(format: "label BEGINSWITH 'Photo,'")).firstMatch
        see(photo, 40)
        photo.tap()
        see(app.staticTexts["photo.jpg"])
        write("What is this?")
        see(app.staticTexts["image/jpeg ffd8"])
        picture("10-photo")
    }

    private func start(_ language: String) {
        app.launchArguments = ["-AppleLanguages", "(\(language))"]
        app.launch()
    }

    private func see(_ element: XCUIElement, _ seconds: TimeInterval = 15, line: UInt = #line) {
        let isThere = element.waitForExistence(timeout: seconds)
        if !isThere { picture("failure") }
        XCTAssertTrue(isThere, "\(element)", line: line)
    }

    private func gone(_ element: XCUIElement, line: UInt = #line) {
        let end = Date.now + 15
        while element.exists, Date.now < end { Thread.sleep(forTimeInterval: 0.2) }
        XCTAssertFalse(element.exists, "\(element)", line: line)
    }

    private func type(_ text: String, into element: XCUIElement, isNew: Bool = false, line: UInt = #line) {
        see(element, line: line)
        element.tap()
        if isNew, let old = element.value as? String { element.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: old.count)) }
        element.typeText(text)
    }

    private func write(_ text: String, line: UInt = #line) {
        let field = app.descendants(matching: .any).matching(NSPredicate(format: "placeholderValue == 'Ask anything'")).firstMatch
        type(text, into: field, line: line)
        app.buttons["Send"].tap()
    }

    private func picture(_ name: String) {
        let made = XCTAttachment(screenshot: app.screenshot())
        made.name = name
        made.lifetime = .keepAlways
        add(made)
    }
}
