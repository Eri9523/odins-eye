import XCTest
@testable import OdinCore

@MainActor
final class SessionTests: XCTestCase {
    let server = FakeTransport()
    var memory = FakeMemory()

    func start(_ state: String = stateText()) async -> Session {
        server.on("GET /state", .status(200, state))
        let session = Session(transport: server, memory: memory, retry: .milliseconds(5))
        await session.refresh()
        return session
    }

    func texts(_ session: Session) -> [String] { session.talk.items.map(\.message.text) }

    func write(_ session: Session, _ text: String) {
        session.draft.text = text
        session.send()
    }

    func testPairsAndKeepsTheTokenAndTheAddress() async throws {
        memory = FakeMemory([:])
        server.on("POST /pair", .status(403, "{}"), .status(200, #"{"token":"new"}"#))
        let session = await start()
        XCTAssertFalse(session.isPaired)
        do { try await session.pair(address: "home.test:1", code: "1"); XCTFail("A wrong code") } catch { XCTAssertEqual(error as? Refused, Refused(status: 403)) }
        XCTAssertFalse(session.isPaired)
        try await session.pair(address: " home.test:1/ ", code: "12345678")
        XCTAssertTrue(session.isPaired)
        XCTAssertEqual(memory.values[.address], "https://home.test:1")
        XCTAssertEqual(memory.values[.token], "new")
        XCTAssertEqual(session.state.chats.map(\.title), ["Old"])
    }

    func testTheTokenNeverGoesWithoutEncryption() async {
        XCTAssertNil(Gateway.url(from: "http://home.test"))
        XCTAssertNil(Gateway.url(from: "ftp://home.test"))
        XCTAssertNil(Gateway.url(from: ""))
        XCTAssertEqual(Gateway.url(from: "https://home.test:8801/x?y")?.absoluteString, "https://home.test:8801")
        XCTAssertNotNil(Gateway.url(from: "http://127.0.0.1:9000"))
    }

    func testAnotherPhoneTakesItsPlace() async {
        let session = await start()
        server.on("GET /state", .status(401, "{}"))
        await session.refresh()
        XCTAssertFalse(session.isPaired)
        XCTAssertNil(memory.values[.token])
    }

    func testAnswerArrivesInPieces() async {
        let session = await start()
        server.on("POST /message", .held([#"{"doing":"web"}"#, "", #"{"delta":"He","isNew":true}"#, #"{"delta":"llo","isNew":false}"#, #"{"steps":["a","b"],"current":1}"#, #"{"later":1}"#], after: [replyText("Hello")]))
        write(session, "  hi  ")
        await eventually("steps") { session.talk.progress.current == 1 }
        XCTAssertEqual(session.talk.progress, .init(unfinished: "Hello", steps: ["a", "b"], current: 1, doing: "web"))
        XCTAssertTrue(session.talk.isWorking)
        server.release()
        await eventually("end") { !session.talk.isWorking }
        XCTAssertEqual(texts(session), ["hi", "Hello"])
        XCTAssertEqual(session.talk.chat, 7)
        XCTAssertEqual(session.talk.progress, .init())
        let sent = server.bodies("POST /message")[0]
        XCTAssertEqual(sent["provider"] as? String, "claude")
        XCTAssertEqual(sent["keep"] as? Bool, true)
        XCTAssertNil(sent["chat"])
    }

    func testGoesOnAfterLosingTheConnection() async {
        let session = await start()
        server.on("POST /message", .cut([#"{"part":"One"}"#, #"{"doing":"web"}"#]))
        server.on("POST /events", .offline, .lines([replyText("Two")]))
        write(session, "hi")
        await eventually("end") { self.texts(session) == ["hi", "One", "Two"] && !session.talk.isWorking }
        XCTAssertEqual(server.bodies("POST /events").last?["from"] as? Int, 2)
        XCTAssertNil(session.talk.notice)
    }

    func testAMessageThatDidNotArriveGoesBackToTheUser() async {
        let session = await start()
        server.on("POST /message", .offline)
        write(session, "hi")
        await eventually("back") { session.draft.text == "hi" }
        XCTAssertEqual(texts(session), [])
        XCTAssertEqual(session.talk.notice, .failed)
    }

    func testEachApprovalIsAskedOnce() async {
        let session = await start()
        server.on("POST /result", .status(200, "{}"))
        let calls = ["a", "b"].map { #"{"call":{"id":"\#($0)","name":"use_server","arguments":{"what":"Bash: \#($0)"}}}"# }
        server.on("POST /message", .held(calls + [#"{"call":{"id":"c","name":"sms","arguments":{}}}"#], after: [#"{"expired":"b"}"#, replyText("Done")]))
        write(session, "hi")
        await eventually("first") { session.approvals.current?.what == "Bash: a" }
        session.approvals.answer(session.approvals.current!, isAllowed: false)
        XCTAssertEqual(session.approvals.current?.what, "Bash: b")
        server.release()
        await eventually("end") { !session.talk.isWorking }
        XCTAssertNil(session.approvals.current)
        await eventually("results") { self.server.bodies("POST /result").count == 2 }
        XCTAssertEqual(Set(server.bodies("POST /result").map { $0["id"] as! String }), ["a", "c"])
        XCTAssertTrue(server.bodies("POST /result").allSatisfy { $0["isError"] as? Bool == true })
    }

    func testMessageWhileItWorks() async {
        let session = await start()
        server.on("POST /message", .held([], after: [replyText("Done")]))
        server.on("POST /more", .status(200, "{}"))
        write(session, "one")
        await eventually("working") { !self.server.bodies("POST /message").isEmpty }
        write(session, "two")
        await eventually("more") { self.server.bodies("POST /more").count == 1 }
        server.release()
        await eventually("end") { !session.talk.isWorking }
        XCTAssertEqual(texts(session), ["one", "two", "Done"])
        XCTAssertEqual(server.bodies("POST /message").count, 1)
    }

    func testAnAppThatStartsAgainGoesOn() async {
        server.on("GET /chats/7", .status(200, #"{"messages":[{"role":"user","text":"old","attachment":null,"senses":[]}]}"#))
        server.on("POST /events", .lines([replyText("Back")]))
        let session = await start(stateText(working: #"{"turn":"x","chat":7,"texts":["new"],"seconds":3}"#))
        await eventually("end") { self.texts(session) == ["old", "new", "Back"] && !session.talk.isWorking }
        await session.refresh()  // It still says that the same answer goes on.
        XCTAssertEqual(texts(session), ["old", "new", "Back"])
        XCTAssertEqual(session.talk.title, "T")
    }

    func testWhoAnswers() async {
        let session = await start(stateText([claude, deepSeek], isIn: false))
        XCTAssertEqual(session.models.all.map(\.label), ["Claude", "Opus", "DeepSeek"])
        XCTAssertEqual(session.models.chosen?.label, "DeepSeek", "Claude cannot answer without a session")
        session.models.isAuto = true
        XCTAssertFalse(session.models.isAuto)
        session.models.choose(session.models.all[1])
        XCTAssertTrue(session.models.isAuto)
        XCTAssertEqual(memory.values[.model], "claude/opus")
    }

    func testTheEndOfTheSessionAsksToSignIn() async {
        let session = await start()
        server.on("POST /message", .lines([#"{"error":"x","signIn":true}"#]))
        write(session, "hi")
        await eventually("sign in") { session.isSigningIn && !session.talk.isWorking }
        XCTAssertNil(session.talk.notice)
    }

    func testOptionsUnderAnAnswer() async throws {
        let session = await start()
        let data = Data(#"{"question":"Go?","options":[{"title":"Yes","detail":"","recommended":true}]}"#.utf8).base64EncodedString()
        server.on("POST /message", .lines([replyText("Ready", extra: #","choice":{"name":"Go?","type":"application/vnd.odinseye.choice+json","data":"\#(data)"}"#)]))
        write(session, "hi")
        await eventually("end") { session.talk.items.count == 2 && !session.talk.isWorking }
        let choice = try XCTUnwrap(session.talk.items[1].message.attachment?.choice)
        session.choose(choice.options[0])
        await eventually("sent") { self.server.bodies("POST /message").count == 2 }
        XCTAssertEqual(server.bodies("POST /message")[1]["text"] as? String, "Yes")
        XCTAssertEqual(server.bodies("POST /message")[1]["chat"] as? Int, 7)
    }
}

final class BlockTests: XCTestCase {
    func testParts() {
        let text = "# Title\nOne\ntwo\n\n- a\n  - b\n2. c\n\n```sh\nls | x\n```\n| h | i |\n|---|:-:|\n| 1 | |\n\n---\n#no"
        XCTAssertEqual(Block.parse(text), [
            .heading("Title"), .paragraph("One\ntwo"), .item("a", marker: "•", level: 0), .item("b", marker: "•", level: 1),
            .item("c", marker: "2.", level: 0), .code("ls | x"), .table([["h", "i"], ["1", ""]]), .rule, .paragraph("#no"),
        ])
    }

    func testUnfinishedText() {
        XCTAssertEqual(Block.parse("```\nx"), [.code("x")])
        XCTAssertEqual(Block.parse("**"), [.paragraph("**")])
        XCTAssertEqual(Block.parse(""), [])
    }
}
