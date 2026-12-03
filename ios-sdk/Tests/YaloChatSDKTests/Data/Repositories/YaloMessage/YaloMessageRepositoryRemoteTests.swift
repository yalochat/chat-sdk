// Copyright (c) Yalochat, Inc. All rights reserved.

import Foundation
import SwiftProtobuf
import Testing
import YaloChatProto
@testable import YaloChatSDK

private actor FakeYaloMessageService: YaloMessageService {
    private(set) var runs: [String] = []
    private(set) var sent: [SdkMessage] = []
    private(set) var closes: Int = 0
    private var listeners: [AsyncStream<PollMessageItem>.Continuation] = []
    private let acknowledges: Bool

    init(acknowledges: Bool = false) {
        self.acknowledges = acknowledges
    }

    var listenerCount: Int {
        listeners.count
    }

    func emit(_ item: PollMessageItem) {
        for listener in listeners {
            listener.yield(item)
        }
    }

    func messages() -> AsyncStream<PollMessageItem> {
        let (stream, continuation): (AsyncStream<PollMessageItem>, AsyncStream<PollMessageItem>.Continuation) =
            AsyncStream.makeStream()
        listeners.append(continuation)
        return stream
    }

    func run(token: String) async -> Bool {
        runs.append(token)
        return acknowledges
    }

    func send(_ message: SdkMessage) async throws {
        sent.append(message)
    }

    func close() {
        closes += 1
    }
}

private struct StaticAuthService: YaloMessageAuthService {
    func authenticate() async throws -> AuthToken {
        AuthToken(accessToken: "access", refreshToken: "", expiresAt: .distantFuture)
    }

    func refresh(_ refreshToken: String) async throws -> AuthToken {
        try await authenticate()
    }
}

@MainActor
struct YaloMessageRepositoryRemoteTests {
    private nonisolated static let now: Date = Date(timeIntervalSince1970: 1_700_000_100)
    // A stream rather than a deadline, so a slow machine only makes the tests slower.
    private let delays: AsyncStream<TimeInterval>
    private let waited: AsyncStream<TimeInterval>.Continuation

    init() {
        (delays, waited) = AsyncStream.makeStream()
    }

    private func repository(_ service: FakeYaloMessageService) -> YaloMessageRepositoryRemote {
        let waited: AsyncStream<TimeInterval>.Continuation = waited
        return YaloMessageRepositoryRemote(
            service: service,
            tokens: TokenRepository(auth: StaticAuthService()),
            now: { Self.now },
            sleep: { seconds in
                waited.yield(seconds)
                try await Task.sleep(nanoseconds: 1_000_000)
            }
        )
    }

    private func firstDelays(_ count: Int) async -> [TimeInterval] {
        var first: [TimeInterval] = []
        for await delay in delays.prefix(count) {
            first.append(delay)
        }
        return first
    }

    private static func textItem(
        id: String = "wi-1",
        text: String = "Hello",
        date: Date? = Date(timeIntervalSince1970: 1_700_000_000),
        status: String = "READ"
    ) -> PollMessageItem {
        var request: Yalo_ExternalChannel_InApp_Sdk_V2_TextMessageRequest = .init()
        request.content.text = text
        request.header = "Header"
        var item: PollMessageItem = PollMessageItem()
        item.id = id
        item.status = status
        item.message.payload = .textMessageRequest(request)
        if let date {
            item.date = Google_Protobuf_Timestamp(date: date)
        }
        return item
    }

    @Test func connectRunsConnectionsWithTheToken() async {
        let service: FakeYaloMessageService = FakeYaloMessageService()
        let repository: YaloMessageRepositoryRemote = repository(service)

        repository.connect()

        #expect(await eventually { await service.runs.first == "access" })
        repository.close()
    }

    @Test func waitsLongerAfterEachRefusedConnectionUpToThirtySeconds() async {
        let service: FakeYaloMessageService = FakeYaloMessageService(acknowledges: false)
        let repository: YaloMessageRepositoryRemote = repository(service)

        // Twice, to show a second call does not open a second line.
        repository.connect()
        repository.connect()

        #expect(await firstDelays(7) == [1, 2, 4, 8, 16, 30, 30])
        repository.close()
    }

    @Test func startsTheWaitsOverAfterAnAcceptedConnection() async {
        let service: FakeYaloMessageService = FakeYaloMessageService(acknowledges: true)
        let repository: YaloMessageRepositoryRemote = repository(service)

        repository.connect()

        #expect(await firstDelays(3) == [1, 1, 1])
        repository.close()
    }

    @Test func pauseStopsConnectingAndResumeStartsAgain() async throws {
        let service: FakeYaloMessageService = FakeYaloMessageService()
        let repository: YaloMessageRepositoryRemote = repository(service)
        repository.connect()
        #expect(await eventually { await !service.runs.isEmpty })

        repository.pause()
        // An attempt already on its way may still land, so wait for the count to settle.
        #expect(await eventually {
            let before: Int = await service.runs.count
            try? await Task.sleep(nanoseconds: 50_000_000)
            return await service.runs.count == before
        })
        let runsWhenPaused: Int = await service.runs.count

        repository.resume()
        #expect(await eventually { await service.runs.count > runsWhenPaused })
        repository.close()
    }

    @Test func closeForgetsWhatWasWaiting() async {
        let service: FakeYaloMessageService = FakeYaloMessageService()
        let repository: YaloMessageRepositoryRemote = repository(service)
        repository.connect()

        repository.close()

        #expect(await eventually { await service.closes == 1 })
    }

    @Test func restartForgetsWhatWasWaitingAndConnectsAgain() async {
        let service: FakeYaloMessageService = FakeYaloMessageService()
        let repository: YaloMessageRepositoryRemote = repository(service)
        repository.connect()
        #expect(await eventually { await !service.runs.isEmpty })

        await repository.restart()
        let runsWhenRestarted: Int = await service.runs.count

        #expect(await service.closes == 1)
        #expect(await eventually { await service.runs.count > runsWhenRestarted })
        repository.close()
    }

    @Test func restartingAPausedLineWaitsForResume() async throws {
        let service: FakeYaloMessageService = FakeYaloMessageService()
        let repository: YaloMessageRepositoryRemote = repository(service)
        repository.connect()
        #expect(await eventually { await !service.runs.isEmpty })
        repository.pause()

        await repository.restart()

        #expect(await service.closes == 1)
        // An attempt already on its way may still land, so wait for the count to settle.
        #expect(await eventually {
            let before: Int = await service.runs.count
            try? await Task.sleep(nanoseconds: 50_000_000)
            return await service.runs.count == before
        })
        repository.close()
    }

    @Test func asksForAGuidanceCardWithTheOpenContext() async throws {
        let service: FakeYaloMessageService = FakeYaloMessageService()
        let repository: YaloMessageRepositoryRemote = repository(service)
        repository.connect()

        try await repository.requestGuidanceCard(openContext: ["source": "product-page", "sku": "37549996"])

        let sent: SdkMessage = try #require(await service.sent.first)
        guard case .guidanceCardRequest(let request) = sent.payload else {
            Issue.record("expected a guidance card request")
            return
        }
        let context: [String: String] = try #require(
            try JSONSerialization.jsonObject(with: Data(request.context.utf8)) as? [String: String]
        )
        #expect(context == ["source": "product-page", "sku": "37549996"])
        #expect(!sent.correlationID.isEmpty)
        #expect(sent.timestamp.date == Self.now)
        #expect(request.timestamp.date == Self.now)
        repository.close()
    }

    @Test func leavesTheContextOutWhenThereIsNone() async throws {
        let service: FakeYaloMessageService = FakeYaloMessageService()
        let repository: YaloMessageRepositoryRemote = repository(service)
        repository.connect()

        try await repository.requestGuidanceCard(openContext: [:])

        let sent: SdkMessage = try #require(await service.sent.first)
        guard case .guidanceCardRequest(let request) = sent.payload else {
            Issue.record("expected a guidance card request")
            return
        }
        #expect(!request.hasContext)
        repository.close()
    }

    @Test func refusesAGuidanceCardWhileClosed() async {
        let service: FakeYaloMessageService = FakeYaloMessageService()
        let repository: YaloMessageRepositoryRemote = repository(service)

        await #expect(throws: YaloMessageRepositoryError.closed) {
            try await repository.requestGuidanceCard(openContext: [:])
        }
    }

    @Test(arguments: [
        (ChatMessage.Feedback.thumbsUp, Yalo_ExternalChannel_InApp_Sdk_V2_FeedbackRating.thumbsUp),
        (.thumbsDown, .thumbsDown),
        (nil, .cleared),
    ] as [(ChatMessage.Feedback?, Yalo_ExternalChannel_InApp_Sdk_V2_FeedbackRating)])
    func sendsTheRatingOfAMessage(feedback: ChatMessage.Feedback?, rating: Yalo_ExternalChannel_InApp_Sdk_V2_FeedbackRating) async throws {
        let service: FakeYaloMessageService = FakeYaloMessageService()
        let repository: YaloMessageRepositoryRemote = repository(service)
        repository.connect()

        try await repository.sendFeedback(feedback, wiId: "wi-1")

        let sent: SdkMessage = try #require(await service.sent.first)
        guard case .messageFeedbackRequest(let request) = sent.payload else {
            Issue.record("expected a message feedback request")
            return
        }
        #expect(request.messageID == "wi-1")
        #expect(request.rating == rating)
        #expect(request.timestamp.date == Self.now)
        #expect(!sent.correlationID.isEmpty)
        repository.close()
    }

    @Test(arguments: [ChatMessage.Feedback.thumbsUp, .thumbsDown, nil] as [ChatMessage.Feedback?])
    func neverSendsAnUnspecifiedRating(feedback: ChatMessage.Feedback?) async throws {
        let service: FakeYaloMessageService = FakeYaloMessageService()
        let repository: YaloMessageRepositoryRemote = repository(service)
        repository.connect()

        try await repository.sendFeedback(feedback, wiId: "wi-1")

        let sent: SdkMessage = try #require(await service.sent.first)
        guard case .messageFeedbackRequest(let request) = sent.payload else {
            Issue.record("expected a message feedback request")
            return
        }
        #expect(request.rating != .unspecified)
        repository.close()
    }

    @Test func refusesARatingWhileClosed() async {
        let repository: YaloMessageRepositoryRemote = repository(FakeYaloMessageService())

        await #expect(throws: YaloMessageRepositoryError.closed) {
            try await repository.sendFeedback(.thumbsUp, wiId: "wi-1")
        }
    }

    @Test func readsACommandTheChannelAsksFor() async throws {
        let service: FakeYaloMessageService = FakeYaloMessageService()
        let repository: YaloMessageRepositoryRemote = repository(service)
        let requests: AsyncStream<CommandRequest> = repository.commandRequests()
        let messages: AsyncStream<ChatMessage> = repository.messages()
        #expect(await eventually { await service.listenerCount == 2 })
        var command: Yalo_ExternalChannel_InApp_Sdk_V2_CustomCommandRequest = .init()
        command.commandID = "getStore"
        command.payload = "{\"id\":1}"
        var item: PollMessageItem = PollMessageItem()
        item.message.correlationID = "c-1"
        item.message.payload = .customCommandRequest(command)

        await service.emit(item)
        await service.emit(Self.textItem())

        var iterator: AsyncStream<CommandRequest>.Iterator = requests.makeAsyncIterator()
        #expect(await iterator.next() == CommandRequest(correlationId: "c-1", commandId: "getStore", payload: "{\"id\":1}"))
        var messageIterator: AsyncStream<ChatMessage>.Iterator = messages.makeAsyncIterator()
        #expect(await messageIterator.next()?.content == "Hello")
    }

    @Test func answersACommandThatRan() async throws {
        let service: FakeYaloMessageService = FakeYaloMessageService()
        let repository: YaloMessageRepositoryRemote = repository(service)
        repository.connect()

        try await repository.answerCommand(Self.custom, result: .success("{\"ok\":true}"))

        let sent: SdkMessage = try #require(await service.sent.first)
        guard case .customCommandResponse(let response) = sent.payload else {
            Issue.record("expected a custom command response")
            return
        }
        #expect(sent.correlationID == "c-1")
        #expect(response.status == .success)
        #expect(response.payload == "{\"ok\":true}")
        repository.close()
    }

    @Test func answersACommandThatFailed() async throws {
        let service: FakeYaloMessageService = FakeYaloMessageService()
        let repository: YaloMessageRepositoryRemote = repository(service)
        repository.connect()

        try await repository.answerCommand(Self.custom, result: .failure(URLError(.badServerResponse)))

        let sent: SdkMessage = try #require(await service.sent.first)
        guard case .customCommandResponse(let response) = sent.payload else {
            Issue.record("expected a custom command response")
            return
        }
        #expect(response.status == .error)
        #expect(response.payload.isEmpty)
        repository.close()
    }

    @Test func refusesToAnswerACommandWhileClosed() async {
        let service: FakeYaloMessageService = FakeYaloMessageService()
        let repository: YaloMessageRepositoryRemote = repository(service)

        await #expect(throws: YaloMessageRepositoryError.closed) {
            try await repository.answerCommand(Self.custom, result: .success(""))
        }
    }

    private static let custom: CommandRequest = CommandRequest(correlationId: "c-1", commandId: "getStore", payload: "")
    private static let cart: CommandRequest = CommandRequest(correlationId: "c-1", commandId: "getCart", payload: "{}", kind: .getCart)

    /// The first command request the repository reads out of `message`.
    private func commandRequest(from message: SdkMessage) async -> CommandRequest? {
        let service: FakeYaloMessageService = FakeYaloMessageService()
        let requests: AsyncStream<CommandRequest> = repository(service).commandRequests()
        _ = await eventually { await service.listenerCount == 1 }
        var item: PollMessageItem = PollMessageItem()
        item.message = message
        await service.emit(item)
        var iterator: AsyncStream<CommandRequest>.Iterator = requests.makeAsyncIterator()
        return await iterator.next()
    }

    private func object(of json: String?) throws -> NSDictionary {
        try #require(try JSONSerialization.jsonObject(with: Data((json ?? "").utf8)) as? NSDictionary)
    }

    @Test func handsACartRequestToTheGetCartCommandAsJson() async throws {
        var message: SdkMessage = SdkMessage()
        message.correlationID = "c-1"
        message.payload = .getCartRequest(.with { request in
            request.cursor = "page-2"
            request.pageSize = 20
            request.timestamp = Google_Protobuf_Timestamp(date: Self.now)
        })

        let request: CommandRequest = try #require(await commandRequest(from: message))

        #expect(request.correlationId == "c-1")
        #expect(request.commandId == "getCart")
        #expect(try object(of: request.payload) == ["cursor": "page-2", "pageSize": 20])
    }

    @Test func handsTheFirstCartPageRequestAsAnEmptyObject() async throws {
        var message: SdkMessage = SdkMessage()
        message.payload = .getCartRequest(.init())

        #expect(await commandRequest(from: message)?.payload == "{}")
    }

    @Test func handsACartChangeToTheUpdateCartProductCommandAsJson() async throws {
        var message: SdkMessage = SdkMessage()
        message.payload = .updateCartProductRequest(.with { request in
            request.sku = "WATER-1L"
            request.units = 0
        })

        let request: CommandRequest = try #require(await commandRequest(from: message))

        #expect(request.commandId == "updateCartProduct")
        #expect(try object(of: request.payload) == ["sku": "WATER-1L", "units": 0])
    }

    @Test func answersTheCartWithTheProductsTheHostReturned() async throws {
        let service: FakeYaloMessageService = FakeYaloMessageService()
        let repository: YaloMessageRepositoryRemote = repository(service)
        repository.connect()
        let page: String = """
            {"products":[{"sku":"WATER-1L","name":"Water","price":12.5,"imagesUrl":["https://cdn/w.png"],\
            "salePrice":10,"unitsAdded":2}],"pageInfo":{"pageSize":20,"nextCursor":"page-2"},"extra":true}
            """

        try await repository.answerCommand(Self.cart, result: .success(page))

        let sent: SdkMessage = try #require(await service.sent.first)
        guard case .getCartResponse(let cart) = sent.payload else {
            Issue.record("expected a get cart response")
            return
        }
        #expect(sent.correlationID == "c-1")
        #expect(cart.status == .success)
        let product = try #require(cart.products.first)
        #expect(product.sku == "WATER-1L")
        #expect(product.price == 12.5)
        #expect(product.salePrice == 10)
        #expect(product.unitsAdded == 2)
        #expect(product.imagesURL == ["https://cdn/w.png"])
        #expect(cart.pageInfo.pageSize == 20)
        #expect(cart.pageInfo.nextCursor == "page-2")
        repository.close()
    }

    @Test(arguments: [Result<String, Error>.success("not json"), .failure(URLError(.cancelled))])
    func answersTheCartAsFailedWhenThereIsNoPageToSend(result: Result<String, Error>) async throws {
        let service: FakeYaloMessageService = FakeYaloMessageService()
        let repository: YaloMessageRepositoryRemote = repository(service)
        repository.connect()

        try await repository.answerCommand(Self.cart, result: result)

        let sent: SdkMessage = try #require(await service.sent.first)
        guard case .getCartResponse(let cart) = sent.payload else {
            Issue.record("expected a get cart response")
            return
        }
        #expect(cart.status == .error)
        #expect(cart.products.isEmpty)
        repository.close()
    }

    @Test func answersACartChangeWithWhetherItWasApplied() async throws {
        let service: FakeYaloMessageService = FakeYaloMessageService()
        let repository: YaloMessageRepositoryRemote = repository(service)
        let change: CommandRequest = CommandRequest(correlationId: "c-1", commandId: "updateCartProduct", payload: "", kind: .updateCartProduct)
        repository.connect()

        try await repository.answerCommand(change, result: .success(""))
        try await repository.answerCommand(change, result: .failure(URLError(.cancelled)))

        let statuses = await service.sent.compactMap { message -> Yalo_ExternalChannel_InApp_Sdk_V2_ResponseStatus? in
            guard case .updateCartProductResponse(let response) = message.payload else {
                return nil
            }
            return response.status
        }
        #expect(statuses == [.success, .error])
        repository.close()
    }

    @Test func sendsTextInTheWireFormat() async throws {
        let service: FakeYaloMessageService = FakeYaloMessageService()
        let repository: YaloMessageRepositoryRemote = repository(service)
        let written: Date = Date(timeIntervalSince1970: 1_700_000_000)
        repository.connect()

        try await repository.send(ChatMessage(role: .user, type: .text, timestamp: written, id: 7, content: "Hello"))

        let sent: SdkMessage = try #require(await service.sent.first)
        guard case .textMessageRequest(let request) = sent.payload else {
            Issue.record("expected a text message request")
            return
        }
        #expect(sent.correlationID == "7")
        #expect(sent.timestamp.date == Self.now)
        #expect(request.timestamp.date == Self.now)
        #expect(request.content.text == "Hello")
        #expect(request.content.timestamp.date == written)
        #expect(request.content.role == .user)
        #expect(request.content.status == .inProgress)
        repository.close()
    }

    @Test func sendsVoiceInTheWireFormat() async throws {
        let service: FakeYaloMessageService = FakeYaloMessageService()
        let repository: YaloMessageRepositoryRemote = repository(service)
        let written: Date = Date(timeIntervalSince1970: 1_700_000_000)
        repository.connect()

        try await repository.send(ChatMessage(
            role: .user,
            type: .voice,
            timestamp: written,
            id: 8,
            voice: VoiceNote(
                duration: 2.5,
                amplitudes: [0.25, 1],
                mediaURL: "media-1",
                mimeType: "audio/mp4",
                fileName: "voice-1.m4a",
                byteCount: 512,
                localFileName: "voice-1.m4a"
            )
        ))

        let sent: SdkMessage = try #require(await service.sent.first)
        guard case .voiceNoteMessageRequest(let request) = sent.payload else {
            Issue.record("expected a voice note message request")
            return
        }
        #expect(sent.correlationID == "8")
        #expect(request.timestamp.date == Self.now)
        #expect(request.content.mediaURL == "media-1")
        #expect(request.content.mediaType == "audio/mp4")
        #expect(request.content.fileName == "voice-1.m4a")
        #expect(request.content.byteCount == 512)
        #expect(request.content.duration == 2.5)
        #expect(request.content.amplitudesPreview == [0.25, 1])
        #expect(request.content.timestamp.date == written)
        #expect(request.content.role == .user)
        #expect(request.content.status == .inProgress)
        repository.close()
    }

    @Test func sendsAnImageInTheWireFormat() async throws {
        let service: FakeYaloMessageService = FakeYaloMessageService()
        let repository: YaloMessageRepositoryRemote = repository(service)
        let written: Date = Date(timeIntervalSince1970: 1_700_000_000)
        repository.connect()

        try await repository.send(ChatMessage(
            role: .user,
            type: .image,
            timestamp: written,
            id: 9,
            content: "Look",
            image: ImageAttachment(
                mediaURL: "media-1",
                mimeType: "image/jpeg",
                fileName: "holiday.jpeg",
                byteCount: 4_096,
                localFileName: "image-1.jpeg"
            )
        ))

        let sent: SdkMessage = try #require(await service.sent.first)
        guard case .imageMessageRequest(let request) = sent.payload else {
            Issue.record("expected an image message request")
            return
        }
        #expect(sent.correlationID == "9")
        #expect(request.timestamp.date == Self.now)
        #expect(request.content.text == "Look")
        #expect(request.content.mediaURL == "media-1")
        #expect(request.content.mediaType == "image/jpeg")
        #expect(request.content.fileName == "holiday.jpeg")
        #expect(request.content.byteCount == 4_096)
        #expect(request.content.timestamp.date == written)
        #expect(request.content.role == .user)
        #expect(request.content.status == .inProgress)
        repository.close()
    }

    @Test func refusesAnImageMessageWithNoPicture() async {
        let repository: YaloMessageRepositoryRemote = repository(FakeYaloMessageService())
        repository.connect()

        await #expect(throws: YaloMessageRepositoryError.unsupported(.image)) {
            try await repository.send(ChatMessage(role: .user, type: .image, timestamp: Self.now))
        }
        repository.close()
    }

    @Test func refusesAVoiceMessageWithNoRecording() async {
        let repository: YaloMessageRepositoryRemote = repository(FakeYaloMessageService())
        repository.connect()

        await #expect(throws: YaloMessageRepositoryError.unsupported(.voice)) {
            try await repository.send(ChatMessage(role: .user, type: .voice, timestamp: Self.now))
        }
        repository.close()
    }

    @Test func turnsVoiceFromTheChannelIntoAgentMessages() async {
        let service: FakeYaloMessageService = FakeYaloMessageService()
        let repository: YaloMessageRepositoryRemote = repository(service)
        var request: Yalo_ExternalChannel_InApp_Sdk_V2_VoiceNoteMessageRequest = .init()
        request.content.mediaURL = "https://cdn/voice.ogg"
        request.content.mediaType = "audio/ogg"
        request.content.fileName = "voice.ogg"
        request.content.byteCount = 1_024
        request.content.duration = 3
        request.content.amplitudesPreview = [0.5]
        request.footer = "Footer"
        var item: PollMessageItem = PollMessageItem()
        item.id = "wi-9"
        item.status = "DELIVERED"
        item.date = Google_Protobuf_Timestamp(date: Self.now)
        item.message.payload = .voiceNoteMessageRequest(request)

        let messages: AsyncStream<ChatMessage> = repository.messages()
        #expect(await eventually { await service.listenerCount == 1 })
        await service.emit(item)

        var iterator: AsyncStream<ChatMessage>.Iterator = messages.makeAsyncIterator()
        #expect(await iterator.next() == ChatMessage(
            role: .agent,
            type: .voice,
            timestamp: Self.now,
            wiId: "wi-9",
            status: .delivered,
            footer: "Footer",
            voice: VoiceNote(
                duration: 3,
                amplitudes: [0.5],
                mediaURL: "https://cdn/voice.ogg",
                mimeType: "audio/ogg",
                fileName: "voice.ogg",
                byteCount: 1_024
            )
        ))
    }

    @Test func turnsImagesFromTheChannelIntoAgentMessages() async {
        let service: FakeYaloMessageService = FakeYaloMessageService()
        let repository: YaloMessageRepositoryRemote = repository(service)
        var request: Yalo_ExternalChannel_InApp_Sdk_V2_ImageMessageRequest = .init()
        request.content.text = "Our menu"
        request.content.mediaURL = "https://cdn/menu.jpg"
        request.content.mediaType = "image/jpeg"
        request.content.fileName = "menu.jpg"
        request.content.byteCount = 2_048
        request.header = "Header"
        var item: PollMessageItem = PollMessageItem()
        item.id = "wi-10"
        item.status = "DELIVERED"
        item.date = Google_Protobuf_Timestamp(date: Self.now)
        item.message.payload = .imageMessageRequest(request)

        let messages: AsyncStream<ChatMessage> = repository.messages()
        #expect(await eventually { await service.listenerCount == 1 })
        await service.emit(item)

        var iterator: AsyncStream<ChatMessage>.Iterator = messages.makeAsyncIterator()
        #expect(await iterator.next() == ChatMessage(
            role: .agent,
            type: .image,
            timestamp: Self.now,
            wiId: "wi-10",
            content: "Our menu",
            status: .delivered,
            header: "Header",
            image: ImageAttachment(
                mediaURL: "https://cdn/menu.jpg",
                mimeType: "image/jpeg",
                fileName: "menu.jpg",
                byteCount: 2_048
            )
        ))
    }

    @Test func turnsVideosFromTheChannelIntoAgentMessages() async {
        let service: FakeYaloMessageService = FakeYaloMessageService()
        let repository: YaloMessageRepositoryRemote = repository(service)
        var request: Yalo_ExternalChannel_InApp_Sdk_V2_VideoMessageRequest = .init()
        request.content.text = "How to set it up"
        request.content.mediaURL = "https://cdn/setup.mp4"
        request.content.mediaType = "video/mp4"
        request.content.fileName = "setup.mp4"
        request.content.byteCount = 8_192
        request.content.duration = 42.5
        request.footer = "Footer"
        var button: Yalo_ExternalChannel_InApp_Sdk_V2_Button = .init()
        button.text = "Thanks"
        button.buttonType = .reply
        request.buttons = [button]
        var item: PollMessageItem = PollMessageItem()
        item.id = "wi-11"
        item.status = "DELIVERED"
        item.date = Google_Protobuf_Timestamp(date: Self.now)
        item.message.payload = .videoMessageRequest(request)

        let messages: AsyncStream<ChatMessage> = repository.messages()
        #expect(await eventually { await service.listenerCount == 1 })
        await service.emit(item)

        var iterator: AsyncStream<ChatMessage>.Iterator = messages.makeAsyncIterator()
        #expect(await iterator.next() == ChatMessage(
            role: .agent,
            type: .video,
            timestamp: Self.now,
            wiId: "wi-11",
            content: "How to set it up",
            status: .delivered,
            footer: "Footer",
            buttons: [MessageButton(text: "Thanks")],
            video: VideoAttachment(
                mediaURL: "https://cdn/setup.mp4",
                mimeType: "video/mp4",
                fileName: "setup.mp4",
                byteCount: 8_192,
                duration: 42.5
            )
        ))
    }

    private func carouselItem(
        _ title: String,
        media: Yalo_ExternalChannel_InApp_Sdk_V2_CarouselMediaType? = nil,
        url: String = "https://cdn/item",
        size: (Int32, Int32)? = nil,
        buttons: [Yalo_ExternalChannel_InApp_Sdk_V2_Button] = []
    ) -> Yalo_ExternalChannel_InApp_Sdk_V2_CarouselItem {
        var item: Yalo_ExternalChannel_InApp_Sdk_V2_CarouselItem = .init()
        item.title = title
        if let media {
            item.media.type = media
            item.media.url = url
            if let size {
                item.media.widthPixels = size.0
                item.media.heightPixels = size.1
            }
        }
        item.buttons = buttons
        return item
    }

    @Test func turnsCarouselsFromTheChannelIntoAgentMessages() async {
        let service: FakeYaloMessageService = FakeYaloMessageService()
        let repository: YaloMessageRepositoryRemote = repository(service)
        var addToCart: Yalo_ExternalChannel_InApp_Sdk_V2_Button = .init()
        addToCart.text = "Add to cart"
        addToCart.buttonType = .postback
        var details: Yalo_ExternalChannel_InApp_Sdk_V2_Button = .init()
        details.text = "View details"
        details.buttonType = .link
        details.url = "https://shop/p/1"
        var request: Yalo_ExternalChannel_InApp_Sdk_V2_CarouselMessageRequest = .init()
        request.header = "Best sellers"
        request.body = "Swipe to see more"
        request.footer = "Prices include VAT"
        request.items = [
            carouselItem("Cola", media: .image, url: "https://cdn/cola.jpg", size: (800, 600), buttons: [addToCart, details]),
            carouselItem("Snacks", media: .video, url: "https://cdn/snacks.mp4"),
            carouselItem("Water"),
        ]
        var item: PollMessageItem = PollMessageItem()
        item.id = "wi-12"
        item.status = "DELIVERED"
        item.date = Google_Protobuf_Timestamp(date: Self.now)
        item.message.payload = .carouselMessageRequest(request)

        let messages: AsyncStream<ChatMessage> = repository.messages()
        #expect(await eventually { await service.listenerCount == 1 })
        await service.emit(item)

        var iterator: AsyncStream<ChatMessage>.Iterator = messages.makeAsyncIterator()
        #expect(await iterator.next() == ChatMessage(
            role: .agent,
            type: .carousel,
            timestamp: Self.now,
            wiId: "wi-12",
            content: "Swipe to see more",
            status: .delivered,
            header: "Best sellers",
            footer: "Prices include VAT",
            carousel: [
                CarouselItem(
                    title: "Cola",
                    media: CarouselMedia(kind: .image, url: "https://cdn/cola.jpg", width: 800, height: 600),
                    buttons: [
                        MessageButton(text: "Add to cart", kind: .postback),
                        MessageButton(text: "View details", kind: .link, url: "https://shop/p/1"),
                    ]
                ),
                CarouselItem(title: "Snacks", media: CarouselMedia(kind: .video, url: "https://cdn/snacks.mp4")),
                CarouselItem(title: "Water"),
            ]
        ))
    }

    @Test func aCarouselMediaThatCannotBeDrawnIsLeftOut() async {
        let service: FakeYaloMessageService = FakeYaloMessageService()
        let repository: YaloMessageRepositoryRemote = repository(service)
        var request: Yalo_ExternalChannel_InApp_Sdk_V2_CarouselMessageRequest = .init()
        request.items = [
            carouselItem("Unknown", media: .unspecified),
            carouselItem("No address", media: .image, url: ""),
        ]
        var item: PollMessageItem = PollMessageItem()
        item.message.payload = .carouselMessageRequest(request)

        let messages: AsyncStream<ChatMessage> = repository.messages()
        #expect(await eventually { await service.listenerCount == 1 })
        await service.emit(item)

        var iterator: AsyncStream<ChatMessage>.Iterator = messages.makeAsyncIterator()
        let received: ChatMessage? = await iterator.next()
        #expect(received?.carousel == [CarouselItem(title: "Unknown"), CarouselItem(title: "No address")])
        #expect(received?.header == nil)
        #expect(received?.footer == nil)
        #expect(received?.content == "")
    }

    @Test func turnsTheButtonsFromTheChannelIntoMessageButtons() async {
        let service: FakeYaloMessageService = FakeYaloMessageService()
        let repository: YaloMessageRepositoryRemote = repository(service)
        let wire: [(String, Yalo_ExternalChannel_InApp_Sdk_V2_ButtonType, String?)] = [
            ("Yes", .reply, nil),
            ("Menu", .postback, nil),
            ("Site", .link, "https://yalo.ai"),
            ("Later", .UNRECOGNIZED(9), nil),
        ]
        var request: Yalo_ExternalChannel_InApp_Sdk_V2_TextMessageRequest = .init()
        request.content.text = "Pick one"
        request.buttons = wire.map { text, type, url in
            var button: Yalo_ExternalChannel_InApp_Sdk_V2_Button = .init()
            button.text = text
            button.buttonType = type
            if let url {
                button.url = url
            }
            return button
        }
        var voice: Yalo_ExternalChannel_InApp_Sdk_V2_VoiceNoteMessageRequest = .init()
        voice.buttons = [request.buttons[0]]
        var image: Yalo_ExternalChannel_InApp_Sdk_V2_ImageMessageRequest = .init()
        image.buttons = [request.buttons[1]]
        let payloads: [SdkMessage.OneOf_Payload] = [
            .textMessageRequest(request),
            .voiceNoteMessageRequest(voice),
            .imageMessageRequest(image),
        ]
        let items: [PollMessageItem] = payloads.map { payload in
            var item: PollMessageItem = PollMessageItem()
            item.message.payload = payload
            return item
        }

        let messages: AsyncStream<ChatMessage> = repository.messages()
        #expect(await eventually { await service.listenerCount == 1 })
        for item in items {
            await service.emit(item)
        }

        var received: [[MessageButton]] = []
        for await message in messages {
            received.append(message.buttons)
            if received.count == 3 {
                break
            }
        }
        #expect(received == [
            [
                MessageButton(text: "Yes"),
                MessageButton(text: "Menu", kind: .postback),
                MessageButton(text: "Site", kind: .link, url: "https://yalo.ai"),
                MessageButton(text: "Later"),
            ],
            [MessageButton(text: "Yes")],
            [MessageButton(text: "Menu", kind: .postback)],
        ])
    }

    @Test func refusesToSendWhileClosed() async {
        let repository: YaloMessageRepositoryRemote = repository(FakeYaloMessageService())

        await #expect(throws: YaloMessageRepositoryError.closed) {
            try await repository.send(ChatMessage(role: .user, type: .text, timestamp: Self.now, content: "Hello"))
        }
    }

    @Test func refusesKindsItCannotSendYet() async {
        let repository: YaloMessageRepositoryRemote = repository(FakeYaloMessageService())
        repository.connect()

        await #expect(throws: YaloMessageRepositoryError.unsupported(.video)) {
            try await repository.send(ChatMessage(role: .user, type: .video, timestamp: Self.now))
        }
        repository.close()
    }

    @Test func turnsTextFromTheChannelIntoAgentMessages() async {
        let service: FakeYaloMessageService = FakeYaloMessageService()
        let repository: YaloMessageRepositoryRemote = repository(service)
        var attachment: PollMessageItem = PollMessageItem()
        attachment.message.payload = .attachmentMessageRequest(.init())

        let messages: AsyncStream<ChatMessage> = repository.messages()
        #expect(await eventually { await service.listenerCount == 1 })
        await service.emit(attachment)
        await service.emit(Self.textItem())
        await service.emit(Self.textItem(id: "wi-2", date: nil, status: ""))

        var received: [ChatMessage] = []
        for await message in messages {
            received.append(message)
            if received.count == 2 {
                break
            }
        }
        #expect(received == [
            ChatMessage(
                role: .agent,
                type: .text,
                timestamp: Date(timeIntervalSince1970: 1_700_000_000),
                wiId: "wi-1",
                content: "Hello",
                status: .read,
                header: "Header"
            ),
            ChatMessage(
                role: .agent,
                type: .text,
                timestamp: Self.now,
                wiId: "wi-2",
                content: "Hello",
                status: .delivered,
                header: "Header"
            ),
        ])
    }
}
