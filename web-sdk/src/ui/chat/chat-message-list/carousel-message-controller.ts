// Copyright (c) Yalochat, Inc. All rights reserved.

import {
  ChatMessage,
  type MessageButton,
} from '@domain/models/chat-message/chat-message';
import type { ReactiveController } from 'lit';
import type { CarouselMessage } from './carousel-message';

const DEFAULT_ASPECT_RATIO = '1 / 1';

export default class CarouselMessageController implements ReactiveController {
  host: CarouselMessage;

  constructor(host: CarouselMessage) {
    this.host = host;
    this.host.addController(this);
  }

  hostConnected() {}

  // Every card uses the ratio of the first media with known sizes, so the
  // cards line up even when their media differ.
  get mediaAspectRatio(): string {
    for (const item of this.host.message.carouselItems) {
      const width = item.media?.widthPixels ?? 0;
      const height = item.media?.heightPixels ?? 0;
      if (width > 0 && height > 0) {
        return `${width} / ${height}`;
      }
    }
    return DEFAULT_ASPECT_RATIO;
  }

  // Reply and postback buttons send their text as the user's reply.
  onButtonClick(button: MessageButton) {
    this.host.dispatchEvent(
      new CustomEvent('yalo-chat-send-text-message', {
        detail: ChatMessage.text({
          role: 'USER',
          timestamp: new Date(),
          content: button.text,
        }),
        bubbles: true,
        composed: true,
      })
    );
  }
}
