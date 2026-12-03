// Copyright (c) Yalochat, Inc. All rights reserved.

import SwiftUI

/// What stands in for a message the SDK cannot draw, such as a carousel with a
/// card that has no media, so the conversation never has a silent hole in it.
struct UnsupportedMessage: View {
    @Environment(\.chatTheme) private var theme: ChatTheme

    var body: some View {
        Text("This message cannot be shown here", bundle: .module)
            .font(theme.font(.body).italic())
            .foregroundStyle(theme.onAssistantMessageBackground)
            .accessibilityIdentifier("yalo-chat-unsupported-message")
    }
}
