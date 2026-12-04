// Copyright (c) Yalochat, Inc. All rights reserved.
import SwiftUI
import UIKit
import YaloChatSDK

/// Renders the SwiftUI chat for the React Native component, which only speaks Objective-C.
@objc(YaloChatHostView)
public final class YaloChatHostView: UIView {
  @objc public var onBack: (() -> Void)?
  /// Hands a command to JavaScript as its request id, command and payload.
  @objc public var onCommand: ((String, String, String) -> Void)?
  /// Asks JavaScript for a user auth token, by request id.
  @objc public var onUserAuthTokenRequest: ((String) -> Void)?

  private var client: YaloChatClient?
  private var commands: [String] = []
  // Commands handed to JavaScript, waiting for it to answer.
  private var pendingCommands: [String: CheckedContinuation<String, Error>] = [:]
  private var configKey: String = ""
  private var theme: ChatTheme = ChatTheme()
  private var showsBackButton: Bool = false
  private var avatar: URL?
  private var avatarLoad: Task<Void, Never>?
  // Kept between configs, so the same picture makes an equal config.
  private var avatarImages: [String: UIImage] = [:]
  private let host: UIHostingController<AnyView> = UIHostingController(rootView: AnyView(EmptyView()))

  override public init(frame: CGRect) {
    super.init(frame: frame)
    host.view.backgroundColor = .clear
    host.view.frame = bounds
    host.view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
    addSubview(host.view)
  }

  required init?(coder: NSCoder) {
    fatalError("init(coder:) is not supported")
  }

  @objc public func setConfig(_ json: String) {
    avatarLoad?.cancel()
    let missing: [String] = avatarImageURIs(of: json).filter { avatarImages[$0] == nil }
    guard !missing.isEmpty else {
      apply(json)
      return
    }
    // The client is built once the avatar pictures are in, so it is built only once.
    avatarLoad = Task { [weak self] in
      for uri in missing {
        guard let url = avatarURL(of: uri),
              let (data, _) = try? await URLSession.shared.data(from: url),
              let image = UIImage(data: data)
        else {
          continue
        }
        self?.avatarImages[uri] = image
      }
      guard !Task.isCancelled else {
        return
      }
      self?.apply(json)
    }
  }

  private func apply(_ json: String) {
    configKey = json
    let provider: @Sendable () async throws -> String? = { [weak self] in
      try await self?.requestUserAuthToken()
    }
    client = clientConfig(of: json, userAuthTokenProvider: provider, avatarImages: avatarImages)
      .map { config in YaloChatClient(config: config) }
    registerCommands()
    render()
  }

  @objc public func setCommands(_ value: [String]) {
    commands = value
    registerCommands()
  }

  /// Answers a command handed to JavaScript with what its handler returned.
  @objc public func resolveCommand(_ requestId: String, succeeded: Bool, payload: String) {
    guard let continuation = pendingCommands.removeValue(forKey: requestId) else {
      return
    }
    if succeeded {
      continuation.resume(returning: payload)
    } else {
      continuation.resume(throwing: CommandFailedError())
    }
  }

  private func registerCommands() {
    guard let client else {
      return
    }
    for command in commands {
      client.registerCommand(command) { [weak self] payload in
        guard let self else {
          throw CommandFailedError()
        }
        return try await self.runInJavaScript(command: command, payload: payload)
      }
    }
  }

  private func runInJavaScript(command: String, payload: String) async throws -> String {
    guard let onCommand else {
      throw CommandFailedError()
    }
    return try await askJavaScript { requestId in onCommand(requestId, command, payload) }
  }

  private func requestUserAuthToken() async throws -> String {
    guard let onUserAuthTokenRequest else {
      throw CommandFailedError()
    }
    return try await askJavaScript(onUserAuthTokenRequest)
  }

  /// Sends a request to JavaScript and waits for it to be resolved.
  private func askJavaScript(_ send: (String) -> Void) async throws -> String {
    let requestId: String = UUID().uuidString
    return try await withCheckedThrowingContinuation { continuation in
      pendingCommands[requestId] = continuation
      send(requestId)
    }
  }

  @objc public func setTheme(_ json: String) {
    theme = chatTheme(of: json)
    render()
  }

  /// Draws the image at the URL as the avatar, or none when it is empty.
  @objc public func setAvatar(_ value: String) {
    avatar = avatarURL(of: value)
    render()
  }

  @objc public func setShowsBackButton(_ value: Bool) {
    showsBackButton = value
    render()
  }

  // The chat reads the scene phase and the keyboard through its view
  // controller, so it joins whichever one React Native placed it in.
  override public func didMoveToWindow() {
    super.didMoveToWindow()
    if window == nil {
      host.willMove(toParent: nil)
      host.removeFromParent()
      return
    }
    if let parent = parentViewController(), host.parent !== parent {
      parent.addChild(host)
      host.didMove(toParent: parent)
    }
  }

  private func parentViewController() -> UIViewController? {
    var responder: UIResponder? = next
    while let current = responder {
      if let controller = current as? UIViewController {
        return controller
      }
      responder = current.next
    }
    return nil
  }

  private func render() {
    guard let client else {
      host.rootView = AnyView(EmptyView())
      return
    }
    let onBack: (() -> Void)? = showsBackButton ? { [weak self] in self?.onBack?() } : nil
    guard let avatar else {
      host.rootView = AnyView(
        Chat(client: client, theme: theme, onBack: onBack)
          .id(configKey)
      )
      return
    }
    host.rootView = AnyView(
      Chat(client: client, theme: theme, onBack: onBack) {
        AsyncImage(url: avatar) { image in
          image.resizable().scaledToFill()
        } placeholder: {
          Color.clear
        }
        .frame(width: avatarSize, height: avatarSize)
        .clipShape(Circle())
      }
      .id(configKey)
    )
  }
}

private let avatarSize: CGFloat = 40

/// Images bundled in a release build can arrive as a path inside the app.
func avatarURL(of value: String) -> URL? {
  if value.isEmpty {
    return nil
  }
  if let url = URL(string: value), url.scheme != nil {
    return url
  }
  return Bundle.main.bundleURL.appendingPathComponent(value)
}

/// The JavaScript handler for a command threw or was missing.
struct CommandFailedError: Error {}

/// The client config React Native sent, with anything left out at its SDK
/// default. `userAuthTokenProvider` is only used when JavaScript has one.
/// `avatarImages` are the loaded pictures of the image avatars, by the URI
/// `avatarImageURIs(of:)` lists. An image avatar whose picture is not there is
/// left out.
func clientConfig(
  of json: String,
  userAuthTokenProvider: (@Sendable () async throws -> String?)? = nil,
  avatarImages: [String: UIImage] = [:]
) -> YaloChatClientConfig? {
  guard let values = object(of: json),
        let channelId = values["channelId"] as? String,
        let organizationId = values["organizationId"] as? String,
        let channelName = values["channelName"] as? String
  else {
    return nil
  }
  // Typed apart from the initializer call, which the type checker cannot solve inline.
  let provider: (@Sendable () async throws -> String?)? =
    values["hasUserAuthTokenProvider"] as? Bool == true ? userAuthTokenProvider : nil
  return YaloChatClientConfig(
    channelId: channelId,
    organizationId: organizationId,
    channelName: channelName,
    userId: values["userId"] as? String,
    userAuthTokenProvider: provider,
    quickReplyType: quickReplyType(of: values["quickReplyType"] as? String),
    welcomeMessageType: welcomeMessageType(of: values["welcomeMessageType"] as? String),
    logLevel: logLevel(of: values["logLevel"] as? String),
    openContext: values["openContext"] as? [String: String] ?? [:],
    sessionMode: sessionMode(of: values["sessionMode"] as? String),
    hideWatermark: values["hideWatermark"] as? Bool ?? false,
    hideVoiceButton: values["hideVoiceButton"] as? Bool ?? false,
    hideAttachmentButton: values["hideAttachmentButton"] as? Bool ?? false,
    hideFeedbackButtons: values["hideFeedbackButtons"] as? Bool ?? false,
    texts: texts(of: values["texts"] as? [String: Any]),
    imageSource: imageSource(of: values["imageSource"] as? String),
    allowedImageNames: values["allowedImageNames"] as? [String] ?? [],
    userMessageAvatar: messageAvatar(of: values["userMessageAvatar"] as? [String: String], images: avatarImages),
    assistantMessageAvatar: messageAvatar(of: values["assistantMessageAvatar"] as? [String: String], images: avatarImages),
    avatarDisplay: values["avatarDisplay"] as? String == "everyMessage" ? .everyMessage : .lastInGroup,
    typingIndicatorType: values["typingIndicatorType"] as? String == "text" ? .text : .threeDots,
    typingIndicatorAvatarPosition: values["typingIndicatorAvatarPosition"] as? String == "below" ? .below : .center,
    showTimestamps: values["showTimestamps"] as? Bool ?? false,
    messageButtonsPosition: values["messageButtonsPosition"] as? String == "insideMessage" ? .insideMessage : .belowMessage
  )
}

/// The URIs of the image avatars in the config, to load before building it.
func avatarImageURIs(of json: String) -> [String] {
  guard let values = object(of: json) else {
    return []
  }
  return ["userMessageAvatar", "assistantMessageAvatar"].compactMap { key in
    (values[key] as? [String: String])?["image"]
  }
}

private func messageAvatar(of values: [String: String]?, images: [String: UIImage]) -> YaloChatMessageAvatar {
  if let text = values?["text"] {
    return .text(text)
  }
  guard let uri = values?["image"], let image = images[uri] else {
    return .none
  }
  return .image(image)
}

/// The default theme with whatever React Native set laid over it. Colors and
/// shapes the iOS SDK does not draw yet are left for when it does.
func chatTheme(of json: String) -> ChatTheme {
  var theme = ChatTheme()
  guard let values = object(of: json) else {
    return theme
  }
  let colors: [(String, WritableKeyPath<ChatTheme, Color>)] = [
    ("background", \.background),
    ("headerBackground", \.headerBackground),
    ("onHeaderBackground", \.onHeaderBackground),
    ("footerBackground", \.footerBackground),
    ("onFooterBackground", \.onFooterBackground),
    ("inputBorderColor", \.inputBorderColor),
    ("inputBackground", \.inputBackground),
    ("sendButtonBackground", \.sendButtonBackground),
    ("onSendButtonBackground", \.onSendButtonBackground),
    ("inputScrollbarColor", \.inputScrollbarColor),
    ("userMessageBackground", \.userMessageBackground),
    ("onUserMessageBackground", \.onUserMessageBackground),
    ("assistantMessageBackground", \.assistantMessageBackground),
    ("onAssistantMessageBackground", \.onAssistantMessageBackground),
    ("assistantMessageBorderColor", \.assistantMessageBorderColor),
    ("typingIndicatorDotColor", \.typingIndicatorDotColor),
    ("quickReplyBackground", \.quickReplyBackground),
    ("onQuickReplyBackground", \.onQuickReplyBackground),
    ("quickReplyBorderColor", \.quickReplyBorderColor),
    ("postbackBackground", \.postbackBackground),
    ("onPostbackBackground", \.onPostbackBackground),
    ("postbackBorderColor", \.postbackBorderColor),
    ("selectedPostbackBackground", \.selectedPostbackBackground),
    ("onSelectedPostbackBackground", \.onSelectedPostbackBackground),
    ("inputPlaceholderColor", \.inputPlaceholderColor),
    ("timestampColor", \.timestampColor),
    ("userAvatarBackground", \.userAvatarBackground),
    ("onUserAvatarBackground", \.onUserAvatarBackground),
    ("assistantAvatarBackground", \.assistantAvatarBackground),
    ("onAssistantAvatarBackground", \.onAssistantAvatarBackground),
    ("carouselCardBackground", \.carouselCardBackground),
    ("onCarouselCardBackground", \.onCarouselCardBackground),
    ("carouselCardBorderColor", \.carouselCardBorderColor),
  ]
  let optionalColors: [(String, WritableKeyPath<ChatTheme, Color?>)] = [
    ("selectedPostbackBorderColor", \.selectedPostbackBorderColor),
    ("disabledSendButtonBackground", \.disabledSendButtonBackground),
    ("feedbackButtonColor", \.feedbackButtonColor),
    ("onDisabledSendButtonBackground", \.onDisabledSendButtonBackground),
  ]
  for (key, path) in optionalColors {
    if let argb = values[key] as? NSNumber {
      theme[keyPath: path] = color(of: argb)
    }
  }
  if let tail = values["messageTailSize"] as? [String: NSNumber] {
    theme.messageTailSize = CGSize(
      width: CGFloat(tail["width"]?.doubleValue ?? 0),
      height: CGFloat(tail["height"]?.doubleValue ?? 0)
    )
  }
  if let fontFamily = values["fontFamily"] as? String {
    theme.fontFamily = fontFamily
  }
  for (key, path) in colors {
    if let argb = values[key] as? NSNumber {
      theme[keyPath: path] = color(of: argb)
    }
  }
  if let padding = values["assistantMessagePadding"] as? NSNumber {
    let all: CGFloat = CGFloat(padding.doubleValue)
    theme.assistantMessagePadding = EdgeInsets(top: all, leading: all, bottom: all, trailing: all)
  }
  if let padding = values["userMessagePadding"] as? NSNumber {
    let all: CGFloat = CGFloat(padding.doubleValue)
    theme.userMessagePadding = EdgeInsets(top: all, leading: all, bottom: all, trailing: all)
  }
  if let width = values["inputScrollbarWidth"] as? NSNumber {
    theme.inputScrollbarWidth = CGFloat(width.doubleValue)
  }
  let shapes: [(String, WritableKeyPath<ChatTheme, ChatShape>)] = [
    ("inputShape", \.inputShape),
    ("quickReplyShape", \.quickReplyShape),
    ("userMessageShape", \.userMessageShape),
    ("assistantMessageShape", \.assistantMessageShape),
    ("postbackShape", \.postbackShape),
  ]
  for (key, path) in shapes {
    if let corners = values[key] as? [String: NSNumber] {
      theme[keyPath: path] = shape(of: corners)
    }
  }
  return theme
}

private func texts(of values: [String: Any]?) -> YaloChatTexts {
  YaloChatTexts(
    inputPlaceholder: values?["inputPlaceholder"] as? String,
    imageNotAllowed: values?["imageNotAllowed"] as? String,
    invalidImageAlertButtonText: values?["invalidImageAlertButtonText"] as? String,
    writingIndicator: values?["writingIndicator"] as? String
  )
}

private func object(of json: String) -> [String: Any]? {
  guard let data = json.data(using: .utf8) else {
    return nil
  }
  return (try? JSONSerialization.jsonObject(with: data)) as? [String: Any]
}

private func color(of argb: NSNumber) -> Color {
  let value = UInt32(truncatingIfNeeded: argb.int64Value)
  return Color(
    .sRGB,
    red: Double((value >> 16) & 0xFF) / 255,
    green: Double((value >> 8) & 0xFF) / 255,
    blue: Double(value & 0xFF) / 255,
    opacity: Double((value >> 24) & 0xFF) / 255
  )
}

private func shape(of corners: [String: NSNumber]) -> ChatShape {
  ChatShape(
    topLeading: CGFloat(corners["topStart"]?.doubleValue ?? 0),
    topTrailing: CGFloat(corners["topEnd"]?.doubleValue ?? 0),
    bottomTrailing: CGFloat(corners["bottomEnd"]?.doubleValue ?? 0),
    bottomLeading: CGFloat(corners["bottomStart"]?.doubleValue ?? 0)
  )
}

private func quickReplyType(of value: String?) -> QuickReplyType {
  switch value {
  case "inline":
    return .inline
  default:
    return .modal
  }
}

private func welcomeMessageType(of value: String?) -> WelcomeMessageType {
  switch value {
  case "verticalQuickReplies":
    return .verticalQuickReplies
  default:
    return .none
  }
}

private func logLevel(of value: String?) -> LogLevel {
  switch value {
  case "debug":
    return .debug
  case "info":
    return .info
  case "error":
    return .error
  case "silent":
    return .silent
  default:
    return .warn
  }
}

private func imageSource(of value: String?) -> ImageSource {
  switch value {
  case "screenshots":
    return .screenshots
  default:
    return .all
  }
}

private func sessionMode(of value: String?) -> SessionMode {
  switch value {
  case "perContext":
    return .perContext
  case "ephemeral":
    return .ephemeral
  default:
    return .shared
  }
}
