// Copyright (c) Yalochat, Inc. All rights reserved.

import type { YaloChatClientConfig } from '@domain/config/chat-config';
import { yaloChatClientConfigContext } from '@domain/config/chat-config-context';
import {
  CarouselLimits,
  visibleCarouselItems,
} from '@domain/models/carousel/carousel-item';
import type { ChatMessage } from '@domain/models/chat-message/chat-message';
import { consume } from '@lit/context';
import { css, html, LitElement, nothing } from 'lit';
import { customElement, property } from 'lit/decorators.js';
import { styleMap } from 'lit/directives/style-map.js';
import CarouselMessageController from './carousel-message-controller';

@customElement('yalo-chat-carousel-message')
export class CarouselMessage extends LitElement {
  static styles = css`
    :host {
      display: block;
      max-width: 100%;
    }

    .cards {
      display: flex;
      align-items: stretch;
      gap: 1rem;
      margin: 0.5rem 0 0;
      padding: 0 0 0.25rem;
      list-style: none;
      overflow-x: auto;
      scroll-snap-type: x mandatory;
      -webkit-overflow-scrolling: touch;
      scrollbar-color: var(--yalo-chat-message-list-scrollbar-color, #bdbdbd)
        var(--yalo-chat-message-list-scrollbar-track-color, transparent);
    }

    .cards::-webkit-scrollbar {
      height: 0.375em;
    }

    .cards::-webkit-scrollbar-track {
      background: var(
        --yalo-chat-message-list-scrollbar-track-color,
        transparent
      );
    }

    .cards::-webkit-scrollbar-thumb {
      background: var(--yalo-chat-message-list-scrollbar-color, #bdbdbd);
      border-radius: 1rem;
    }

    .card {
      display: flex;
      flex-direction: column;
      flex: 0 0 70%;
      max-width: 14rem;
      gap: 0.5rem;
      box-sizing: border-box;
      scroll-snap-align: start;
      background: var(--yalo-chat-carousel-card-background, #ffffff);
      border: 1px solid var(--yalo-chat-carousel-card-border-color, #dde4ec);
      border-radius: 1rem;
      padding: 1rem;
      color: var(--yalo-chat-carousel-card-color, #111111);
    }

    .media-wrap {
      width: 100%;
      overflow: hidden;
      border-radius: 0.125em;
      background: #f1f3f6;
      flex-shrink: 0;
    }

    .media {
      display: block;
      width: 100%;
      height: 100%;
      object-fit: cover;
    }

    .media-missing {
      display: flex;
      align-items: center;
      justify-content: center;
      width: 100%;
      height: 100%;
    }

    .media-missing .yalo-icon {
      font-size: 2rem;
      opacity: 0.4;
    }

    .media-missing .missing-icon {
      width: 2rem;
      height: 2rem;
      opacity: 0.4;
    }

    .yalo-icon[data-icon='image']::before {
      content: var(--yalo-chat-icon-image, 'image');
    }

    .title {
      display: -webkit-box;
      -webkit-box-orient: vertical;
      -webkit-line-clamp: var(--yalo-chat-carousel-title-lines);
      line-clamp: var(--yalo-chat-carousel-title-lines);
      overflow: hidden;
      white-space: pre-line;
      margin: 0;
      word-break: break-word;
      font-size: 1rem;
      font-weight: 600;
      color: inherit;
    }

    .buttons {
      display: flex;
      flex-direction: column;
      gap: var(--yalo-chat-buttons-gap, 0.5rem);
      margin-top: auto;
    }

    .buttons button,
    .buttons a {
      display: inline-flex;
      align-items: center;
      justify-content: center;
      gap: 0.5rem;
      padding: var(--yalo-chat-buttons-padding, 0.5rem);
      border: 1px solid var(--yalo-chat-buttons-border-color, #9db1c8);
      border-radius: var(--yalo-chat-buttons-border-radius, 0.5rem);
      background: var(--yalo-chat-buttons-background, transparent);
      color: var(--yalo-chat-buttons-color, #111111);
      font-size: var(--yalo-chat-buttons-font-size, 0.875rem);
      font-family: inherit;
      text-align: center;
      text-decoration: none;
      cursor: pointer;
      min-width: 0;
    }

    .buttons button:hover,
    .buttons a:hover {
      background-color: var(--yalo-chat-buttons-hover-background, #dde4ec);
    }

    .buttons button[aria-pressed='true'] {
      background: var(--yalo-chat-buttons-selected-background, #dde4ec);
      color: var(--yalo-chat-buttons-selected-color, #111111);
    }

    .label {
      min-width: 0;
      overflow: hidden;
      white-space: nowrap;
      text-overflow: ellipsis;
    }

    .arrow {
      display: flex;
      align-items: center;
      flex-shrink: 0;
      font-size: 1rem;
    }

    .yalo-icon {
      font-size: var(--yalo-chat-assistant-message-icon-font-size, 1rem);
      font-family: var(
        --yalo-chat-icon-font-family,
        'Material Symbols Outlined'
      );
      font-weight: var(--yalo-chat-icon-font-weight, normal);
      line-height: 1;
      font-feature-settings: 'liga';
    }

    .yalo-icon[data-icon='arrow-forward']::before {
      content: var(--yalo-chat-icon-arrow-forward, 'arrow_forward');
    }

    .yalo-icon-img {
      width: var(--yalo-chat-assistant-message-icon-font-size, 1rem);
      height: var(--yalo-chat-assistant-message-icon-font-size, 1rem);
      object-fit: contain;
      vertical-align: middle;
    }
  `;

  @consume({ context: yaloChatClientConfigContext })
  config?: YaloChatClientConfig;

  private _controller = new CarouselMessageController(this);

  @property({ attribute: false })
  message!: ChatMessage;

  render() {
    const items = visibleCarouselItems(this.message.carouselItems);
    const mediaStyle = styleMap({
      aspectRatio: this._controller.mediaAspectRatio,
    });

    return html`
      <ul
        class="cards"
        style="--yalo-chat-carousel-title-lines: ${CarouselLimits.maxTitleLines}"
      >
        ${items.map(
          (item, cardIndex) => html`
            <li class="card">
              <div class="media-wrap" style=${mediaStyle}>
                ${item.media && this._controller.hasFailed(item.media.url)
                  ? html`<div class="media-missing">
                      ${this.config?.icons?.image
                        ? html`<img
                            class="yalo-icon-img missing-icon"
                            src=${this.config.icons.image}
                            alt=""
                            aria-hidden="true"
                          />`
                        : html`<span
                            class="yalo-icon"
                            data-icon="image"
                            aria-hidden="true"
                          ></span>`}
                    </div>`
                  : item.media?.type === 'video'
                    ? html`<video
                        class="media"
                        src=${item.media.url}
                        controls
                        preload="metadata"
                        @error=${() =>
                          this._controller.onMediaError(item.media!.url)}
                      ></video>`
                    : html`<img
                        class="media"
                        src=${item.media?.url ?? ''}
                        alt=${item.title}
                        loading="lazy"
                        @error=${() =>
                          this._controller.onMediaError(item.media?.url ?? '')}
                      />`}
              </div>
              ${item.title ? html`<p class="title">${item.title}</p>` : nothing}
              ${item.buttons.length > 0
                ? html`<div class="buttons">
                    ${item.buttons.map((button, buttonIndex) =>
                      button.type === 'link' && button.url
                        ? html`<a
                            href=${button.url}
                            target="_blank"
                            rel="noopener noreferrer"
                          >
                            <span class="label">${button.text}</span>
                            <span class="arrow">
                              ${this.config?.icons?.arrowForward
                                ? html`<img
                                    class="yalo-icon-img"
                                    src=${this.config.icons.arrowForward}
                                    alt=""
                                    aria-hidden="true"
                                  />`
                                : html`<span
                                    class="yalo-icon"
                                    data-icon="arrow-forward"
                                    aria-hidden="true"
                                  ></span>`}
                            </span>
                          </a>`
                        : html`<button
                            type="button"
                            aria-pressed=${button.selected === true}
                            @click=${() =>
                              this._controller.onButtonClick(
                                cardIndex,
                                buttonIndex
                              )}
                          >
                            <span class="label">${button.text}</span>
                          </button>`
                    )}
                  </div>`
                : nothing}
            </li>
          `
        )}
      </ul>
    `;
  }
}
