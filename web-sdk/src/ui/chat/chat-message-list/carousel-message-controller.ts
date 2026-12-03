// Copyright (c) Yalochat, Inc. All rights reserved.

import { ChatMessage } from '@domain/models/chat-message/chat-message';
import type { MessageButtonSelected } from '@domain/models/chat-events/message-button-selected';
import type { ReactiveController } from 'lit';
import type { CarouselMessage } from './carousel-message';

const DEFAULT_ASPECT_RATIO = '1 / 1';

export default class CarouselMessageController implements ReactiveController {
  host: CarouselMessage;

  constructor(host: CarouselMessage) {
    this.host = host;
    this.host.addController(this);
  }

  // Urls of media that could not be loaded, shown as an empty image.
  private _failedMedia: ReadonlySet<string> = new Set();

  hostConnected() {}

  hasFailed(url: string): boolean {
    return this._failedMedia.has(url);
  }

  onMediaError(url: string) {
    this._failedMedia = new Set([...this._failedMedia, url]);
    this.host.requestUpdate();
  }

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

  // Marks the tapped reply or postback button as the selected one on its
  // card and sends its full text as the user's reply. Indexes are used
  // because the drawn labels may be shortened.
  onButtonClick(cardIndex: number, buttonIndex: number) {
    const button =
      this.host.message.carouselItems[cardIndex]?.buttons[buttonIndex];
    if (!button) {
      return;
    }
    const selected: MessageButtonSelected = {
      message: this.host.message,
      button,
      cardIndex,
    };
    this.host.dispatchEvent(
      new CustomEvent('yalo-chat-message-button-selected', {
        detail: selected,
        bubbles: true,
        composed: true,
      })
    );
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
