// Copyright (c) Yalochat, Inc. All rights reserved.

import type { YaloChatClientConfig } from '@domain/config/chat-config';
import { yaloChatClientConfigContext } from '@domain/config/chat-config-context';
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
      gap: var(--yalo-chat-carousel-gap, 0.75rem);
      margin: 0.5rem 0 0;
      padding: 0 0 0.25rem;
      list-style: none;
      overflow-x: auto;
      scroll-snap-type: x mandatory;
    }

    .card {
      display: flex;
      flex-direction: column;
      flex: 0 0 240px;
      box-sizing: border-box;
      overflow: hidden;
      scroll-snap-align: start;
      background: var(--yalo-chat-carousel-card-background, #ffffff);
      border: 1px solid var(--yalo-chat-carousel-card-border-color, #dde4ec);
      border-radius: var(--yalo-chat-carousel-card-border-radius, 1rem);
    }

    .media {
      display: block;
      width: 100%;
      object-fit: cover;
      background: var(--yalo-chat-carousel-media-background, #dde4ec);
    }

    .content {
      display: flex;
      flex: 1;
      flex-direction: column;
      gap: 0.5rem;
      padding: var(--yalo-chat-carousel-card-padding, 0.75rem);
    }

    .title {
      margin: 0;
      word-break: break-word;
      font-size: var(--yalo-chat-carousel-card-title-font-size, 1rem);
      font-weight: var(--yalo-chat-carousel-card-title-font-weight, 600);
    }

    .buttons {
      display: flex;
      flex-direction: column;
      gap: var(--yalo-chat-buttons-gap, 0.5rem);
      margin-top: auto;
    }

    .buttons button,
    .buttons a {
      padding: var(--yalo-chat-buttons-padding, 0.5rem);
      border: 1px solid var(--yalo-chat-buttons-border-color, #9db1c8);
      border-radius: var(--yalo-chat-buttons-border-radius, 0.5rem);
      background: var(--yalo-chat-buttons-background, transparent);
      color: var(--yalo-chat-buttons-color, #111111);
      font-size: var(--yalo-chat-buttons-font-size, 0.875rem);
      cursor: pointer;
      word-break: break-word;
    }

    .buttons a {
      display: flex;
      align-items: center;
      justify-content: center;
      gap: 0.5rem;
      text-align: center;
      text-decoration: none;
    }

    .buttons button:hover,
    .buttons a:hover {
      background-color: var(--yalo-chat-buttons-hover-background, #dde4ec);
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
    const items = this.message.carouselItems;
    if (items.length === 0) {
      return nothing;
    }
    const mediaStyle = styleMap({
      aspectRatio: this._controller.mediaAspectRatio,
    });

    return html`
      <ul class="cards">
        ${items.map(
          (item) => html`
            <li class="card">
              ${item.media?.type === 'image'
                ? html`<img
                    class="media"
                    style=${mediaStyle}
                    src=${item.media.url}
                    alt=${item.title}
                    loading="lazy"
                  />`
                : nothing}
              ${item.media?.type === 'video'
                ? html`<video
                    class="media"
                    style=${mediaStyle}
                    src=${item.media.url}
                    controls
                    preload="metadata"
                  ></video>`
                : nothing}
              <div class="content">
                ${item.title
                  ? html`<p class="title">${item.title}</p>`
                  : nothing}
                ${item.buttons.length > 0
                  ? html`<div class="buttons">
                      ${item.buttons.map((button) =>
                        button.type === 'link' && button.url
                          ? html`<a
                              href=${button.url}
                              target="_blank"
                              rel="noopener noreferrer"
                            >
                              ${button.text}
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
                              @click=${() =>
                                this._controller.onButtonClick(button)}
                            >
                              ${button.text}
                            </button>`
                      )}
                    </div>`
                  : nothing}
              </div>
            </li>
          `
        )}
      </ul>
    `;
  }
}
