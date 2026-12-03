// Copyright (c) Yalochat, Inc. All rights reserved.

import type { ReactiveController } from 'lit';
import type { YaloChatWindow } from './yalo-chat-window';
import {
  ChatMessage,
  type MessageButton,
} from '@domain/models/chat-message/chat-message';
import type { AddToCart } from '@domain/models/chat-events/add-to-cart';
import type { ChangeQuantity } from '@domain/models/chat-events/change-quantity';
import type { ProductConfirmationClicked } from '@domain/models/chat-events/product-confirmation-clicked';
import type { MessageFeedbackChanged } from '@domain/models/chat-events/message-feedback-changed';
import type { MessageButtonSelected } from '@domain/models/chat-events/message-button-selected';
import type { PageInfo } from '@domain/common/page';
import type {
  CustomCommandRequest,
  GetCartRequest,
  SdkMessage,
  SdkMessageAck,
  UpdateCartProductRequest,
} from '@domain/models/events/external_channel/in_app/sdk/sdk_message';
import type { ChatCommandCallback } from '@domain/models/command/chat-command';
import type {
  CustomCommandHandler,
  GetCartHandler,
  GetCartResult,
} from '@domain/models/command/channel-command';
import { computeEffectiveAuthUserId, computeSessionId } from '@common/session';
import { ChatMessageRepositoryLocal } from '@data/repositories/chat-message/chat-message-repository-local';
import { YaloMessageRepositoryRemote } from '@data/repositories/yalo-message/yalo-message-repository-remote';
import { YaloMessageAuthServiceRemote } from '@data/services/yalo-message/yalo-message-auth-service-remote';
import { YaloMessageServiceWebSocket } from '@data/services/yalo-message/yalo-message-service-websocket';
import { TokenRepositoryLocal } from '@data/repositories/token/token-repository-local';
import { YaloMediaServiceRemote } from '@data/services/yalo-media/yalo-media-service-remote';
import { Product } from '@domain/models/product/product';

export default class YaloChatWindowController implements ReactiveController {
  host: YaloChatWindow;

  chatMessages: Array<ChatMessage> = [];

  pageInfo?: PageInfo = undefined;

  isLoadingMessages: boolean = false;

  isWriting: boolean = false;

  chatStatusText: string = '';

  private readonly _messagePageSize = 500;
  private readonly _writingTimeoutMs = 30000;
  private readonly _messageAckTimeoutMs = 10000;
  private _writingTimeout?: ReturnType<typeof setTimeout>;
  private _guidanceCardRequested = false;
  private _messagesLoaded = false;
  private _isReady = false;
  private _pendingUserTexts: string[] = [];
  private _pendingAckTimers = new Map<string, ReturnType<typeof setTimeout>>();
  // Resolves true once connected, or false if the chat is removed first, so
  // nothing waiting on a chat that is gone waits forever.
  private _resolveConnected!: (connected: boolean) => void;
  private _connected = this._newConnected();

  private static readonly _DB_NAME = 'YaloChatMessages';
  private static readonly _DB_VERSION = 1;

  private _newConnected(): Promise<boolean> {
    return new Promise((resolve) => {
      this._resolveConnected = resolve;
    });
  }

  // Every controller on the page, so wiping storage can reach all of them
  // and not only the chat of the client that asked.
  private static readonly _controllers = new Set<YaloChatWindowController>();

  // Deletes every stored message, whatever session it belongs to, then
  // empties every chat on the page.
  static async clearAllMessages(): Promise<void> {
    const db = await YaloChatWindowController._openDb();
    try {
      const result = await ChatMessageRepositoryLocal.clearAll(db);
      if (!result.ok) {
        console.error('Unable to clear messages', result.error);
        return;
      }
    } finally {
      db.close();
    }
    await Promise.all(
      [...YaloChatWindowController._controllers].map((controller) =>
        controller._messagesCleared()
      )
    );
  }

  // Deletes every stored message and token, then has every chat on the page
  // start over as a new person.
  static async logout(): Promise<void> {
    const db = await YaloChatWindowController._openDb();
    try {
      const [messages, tokens] = await Promise.all([
        ChatMessageRepositoryLocal.clearAll(db),
        TokenRepositoryLocal.clearAll(db),
      ]);
      const failed = [messages, tokens].find((result) => !result.ok);
      if (failed && !failed.ok) {
        console.error('Unable to log out', failed.error);
        return;
      }
    } finally {
      db.close();
    }
    await Promise.all(
      [...YaloChatWindowController._controllers].map((controller) =>
        controller._loggedOut()
      )
    );
  }

  private static _openDb(): Promise<IDBDatabase> {
    return new Promise((resolve, reject) => {
      const request = indexedDB.open(
        YaloChatWindowController._DB_NAME,
        YaloChatWindowController._DB_VERSION
      );

      request.onupgradeneeded = (event) => {
        const db = (event.target as IDBOpenDBRequest).result;
        ChatMessageRepositoryLocal.upgrade(db);
        TokenRepositoryLocal.upgrade(db);
      };

      request.onsuccess = () => resolve(request.result);
      request.onerror = () => reject(request.error);
    });
  }

  constructor(host: YaloChatWindow) {
    this.host = host;
    this.host.addController(this);
  }

  private _handleEphemeralPageHide = () => {
    this.host.yaloMessageRepository.unsubscribeMessages();
    this._disposeEphemeralSession();
  };

  private _releaseEphemeralLock?: () => void;

  private static _ephemeralLockName(sessionId: string): string {
    return `yalo-chat:ephemeral:${sessionId}`;
  }

  // Claims a lock for as long as this document lives. The browser releases it
  // on unload, on a crash and on a tab close alike, which makes "nobody holds
  // this lock" the signal that a session is abandoned.
  private _holdEphemeralLock(sessionId: string): Promise<void> {
    return new Promise((resolve) => {
      if (navigator.locks === undefined) {
        resolve();
        return;
      }
      navigator.locks
        .request(
          YaloChatWindowController._ephemeralLockName(sessionId),
          { ifAvailable: true },
          (lock) => {
            resolve();
            if (lock === null) {
              return;
            }
            return new Promise<void>((release) => {
              this._releaseEphemeralLock = release;
            });
          }
        )
        .catch(() => resolve());
    });
  }

  // Reclaims every ephemeral session no document holds a lock for. Covers the
  // reload, the crash and the tab close in one pass, since all three release
  // the lock while a session live in another tab keeps holding it.
  private async _reclaimAbandonedEphemeralSessions(
    db: IDBDatabase
  ): Promise<void> {
    // Without locks there is no way to tell an abandoned session apart from one
    // a second tab is using, and guessing wrong would cut that tab off.
    if (navigator.locks === undefined) {
      this.host.logger.debug('Web Locks unavailable, skipping reclamation');
      return;
    }

    const listed = await TokenRepositoryLocal.listEphemeralSessions(db);
    if (!listed.ok) {
      this.host.logger.error('Unable to list ephemeral sessions', {
        error: listed.error,
      });
      return;
    }

    const ownership = await Promise.all(
      listed.value.map(async (sessionId) => ({
        sessionId,
        abandoned: await navigator.locks.request(
          YaloChatWindowController._ephemeralLockName(sessionId),
          { ifAvailable: true },
          (lock) => lock !== null
        ),
      }))
    );
    await this._clearSessions(
      db,
      ownership
        .filter((entry) => entry.abandoned)
        .map((entry) => entry.sessionId)
    );
  }

  // Reclaims ephemeral sessions left by builds that shipped before the flag
  // existed. Runs in every session mode, since a customer may have moved off
  // ephemeral since, and nothing else would ever reach those records. No lock
  // is probed because those builds took none, and an ephemeral token is
  // disposable by design, so the worst case is one re-authentication.
  private async _reclaimLegacyEphemeralSessions(
    db: IDBDatabase
  ): Promise<void> {
    const listed = await TokenRepositoryLocal.listLegacyEphemeralSessions(db);
    if (!listed.ok) {
      this.host.logger.error('Unable to list legacy ephemeral sessions', {
        error: listed.error,
      });
      return;
    }
    await this._clearSessions(db, listed.value);
  }

  private async _clearSessions(
    db: IDBDatabase,
    sessionIds: string[]
  ): Promise<void> {
    if (sessionIds.length === 0) {
      return;
    }
    const [tokens, messages] = await Promise.all([
      TokenRepositoryLocal.clearSessions(db, sessionIds),
      ChatMessageRepositoryLocal.clearSessions(db, sessionIds),
    ]);
    if (!tokens.ok || !messages.ok) {
      this.host.logger.error('Unable to reclaim ephemeral sessions', {
        error: tokens.ok ? messages : tokens,
      });
      return;
    }
    this.host.logger.debug('Reclaimed ephemeral sessions', {
      count: sessionIds.length,
    });
  }

  // Drops this session's messages and token before releasing the connection.
  // Runs on every teardown path we control, since an ephemeral session must
  // never outlive the window that created it.
  private _disposeEphemeralSession(): void {
    const messageRepo = this.host.chatMessageRepository;
    const tokenRepo = this._tokenRepository;
    // Unmounting leaves the document alive, so the lock has to be handed back
    // explicitly. Whatever this teardown fails to delete becomes reclaimable.
    this._releaseEphemeralLock?.();
    this._releaseEphemeralLock = undefined;
    Promise.all([
      messageRepo.clearSession(),
      tokenRepo?.clearSession(),
    ]).finally(() => messageRepo.dispose());
  }

  private _handleVisibilityChange = () => {
    if (document.visibilityState !== 'visible') {
      return;
    }
    if (!this._messagesLoaded) {
      return;
    }
    this._syncFromStorage();
  };

  private async _syncFromStorage(): Promise<void> {
    const result = await this.host.chatMessageRepository.getChatMessagePageDesc(
      null,
      this._messagePageSize
    );
    if (!result.ok) {
      this.host.logger.error('Unable to sync messages from storage', {
        error: result.error,
      });
      return;
    }
    const freshPage = result.value.data;
    const freshIds = new Set(freshPage.map((m) => m.id));
    const older = this.chatMessages.filter((m) => !freshIds.has(m.id));
    this.chatMessages = [...freshPage, ...older];
    this.host.logger.debug('Synced messages from storage', {
      count: this.chatMessages.length,
    });
    this.host.requestUpdate();
  }

  private _tokenRepository?: TokenRepositoryLocal;

  // Method used to create all new dependencies to be injected to all components
  async hostConnected() {
    YaloChatWindowController._controllers.add(this);
    if (this.host.config.logLevel) {
      this.host.logger.currentLevel = this.host.config.logLevel;
    }
    const ephemeralToken =
      this.host.config.sessionMode === 'ephemeral'
        ? crypto.randomUUID()
        : undefined;
    const sessionId = computeSessionId(this.host.config, ephemeralToken);
    const db = await YaloChatWindowController._openDb();
    this.host.chatMessageRepository = new ChatMessageRepositoryLocal(
      db,
      sessionId
    );

    const authService = new YaloMessageAuthServiceRemote(
      import.meta.env.VITE_YALO_API_BASE_URL,
      {
        ...this.host.config,
        userId: computeEffectiveAuthUserId(this.host.config, ephemeralToken),
      }
    );
    const isEphemeral = this.host.config.sessionMode === 'ephemeral';
    const tokenRepository = new TokenRepositoryLocal(
      db,
      sessionId,
      authService,
      isEphemeral
    );
    this._tokenRepository = tokenRepository;

    await this._reclaimLegacyEphemeralSessions(db);
    if (isEphemeral) {
      await this._holdEphemeralLock(sessionId);
      await this._reclaimAbandonedEphemeralSessions(db);
      window.addEventListener('pagehide', this._handleEphemeralPageHide);
    }
    document.addEventListener('visibilitychange', this._handleVisibilityChange);
    const mediaService = new YaloMediaServiceRemote(
      import.meta.env.VITE_YALO_API_BASE_URL,
      tokenRepository
    );
    const messageService = new YaloMessageServiceWebSocket(
      import.meta.env.VITE_YALO_API_BASE_URL,
      tokenRepository
    );
    this.host.yaloMessageRepository = new YaloMessageRepositoryRemote(
      messageService,
      mediaService
    );
    this.host.yaloMediaService = mediaService;
    this.host.logger.debug('Initialized with config', this.host.config);

    const pages = await this.host.chatMessageRepository.getChatMessagePageDesc(
      null, // First page
      this._messagePageSize
    );

    if (pages.ok) {
      this.chatMessages = [...pages.value.data];
      this.pageInfo = pages.value.pageInfo;
      this.host.logger.debug('Fetching messages succeeded', {
        pageInfo: this.pageInfo,
      });
    } else {
      this.host.logger.error('Unable to fetch messages');
    }
    this._messagesLoaded = true;
    this.host.requestUpdate();

    // Subscribe to incoming message stream
    this.host.yaloMessageRepository.subscribeToMessages(this.onMessageReceived);

    // The repositories are set, so programmatic sends are safe now. Flush any
    // text that was requested before the window finished connecting.
    this._isReady = true;
    const pending = this._pendingUserTexts;
    this._pendingUserTexts = [];
    for (const text of pending) {
      await this.sendUserText(text);
    }

    if (this.host.open) {
      await this.requestGuidanceCardIfEmpty();
    }
    this._resolveConnected(true);
  }

  // Empties the chat once storage has been wiped, greeting the user again the
  // same way a brand new chat does. A chat still connecting does it once it
  // has, and one removed before that reads the wiped storage if it comes back.
  private async _messagesCleared(): Promise<void> {
    if (!(await this._connected)) {
      return;
    }
    // An empty chat already got its greeting, asking again would repeat it.
    if (this.chatMessages.length > 0) {
      this._guidanceCardRequested = false;
    }
    await this._startOver();
  }

  // Reconnects with a new token once storage has been wiped, so the backend
  // talks to a new person, and greets them as a brand new chat does.
  private async _loggedOut(): Promise<void> {
    if (!(await this._connected)) {
      return;
    }
    this.host.yaloMessageRepository.unsubscribeMessages();
    // A token issued while storage was being wiped belongs to the old person.
    await this._tokenRepository?.clearSession();
    this.host.yaloMessageRepository.subscribeToMessages(this.onMessageReceived);
    this._guidanceCardRequested = false;
    await this._startOver();
  }

  private async _startOver(): Promise<void> {
    for (const timer of this._pendingAckTimers.values()) {
      clearTimeout(timer);
    }
    this._pendingAckTimers.clear();
    clearTimeout(this._writingTimeout);
    this.isWriting = false;
    this.chatMessages = [];
    this.pageInfo = undefined;
    this.host.requestUpdate();
    this.host.logger.debug('Cleared messages');
    if (this.host.open) {
      await this.requestGuidanceCardIfEmpty();
    }
  }

  async requestGuidanceCardIfEmpty(): Promise<void> {
    if (this._guidanceCardRequested) {
      return;
    }
    if (!this._messagesLoaded) {
      return;
    }
    if (this.chatMessages.length > 0) {
      return;
    }
    this._guidanceCardRequested = true;
    const context = this.host.openContext ?? this.host.config.openContext;
    const result = await this.host.yaloMessageRepository.requestGuidanceCard(
      this.host.config.target,
      context ? JSON.stringify(context) : undefined
    );
    if (!result.ok) {
      this.host.logger.error('Unable to request guidance cards', {
        error: result.error,
      });
      return;
    }
    this._startWritingIndicator();
  }

  // Shows the loading animation and schedules its automatic removal. The
  // indicator is also cleared early when a message arrives. Any indicator
  // already in flight is reset so its timeout does not fire prematurely.
  private _startWritingIndicator(): void {
    clearTimeout(this._writingTimeout);
    this.isWriting = true;
    this.host.requestUpdate();
    this._writingTimeout = setTimeout(() => {
      this.isWriting = false;
      this.host.requestUpdate();
    }, this._writingTimeoutMs);
  }

  async sendTextMessage(e: CustomEvent) {
    await this._deliverUserMessage(e.detail as ChatMessage);
  }

  // Sends a text message on the user's behalf, as if they had typed it in the
  // footer. Empty or whitespace-only text is ignored. Calls that arrive before
  // the window has finished connecting are buffered and flushed once ready.
  async sendUserText(content: string): Promise<void> {
    const text = content.trim();
    if (!text) {
      return;
    }
    if (!this._isReady) {
      this._pendingUserTexts.push(text);
      return;
    }
    const message = ChatMessage.text({
      role: 'USER',
      timestamp: new Date(),
      content: text,
    });
    await this._deliverUserMessage(message);
  }

  private async _deliverUserMessage(textMessage: ChatMessage): Promise<void> {
    const localResult =
      await this.host.chatMessageRepository.insertChatMessage(textMessage);

    if (localResult.ok) {
      this.host.logger.debug('Message inserted successfully');
      this.chatMessages = [localResult.value, ...this.chatMessages];
      this.host.requestUpdate();
      const yaloResult = await this.host.yaloMessageRepository.insertMessage(
        localResult.value
      );
      if (!yaloResult.ok) {
        this.host.logger.error('Unable to send message to Yalo', {
          error: yaloResult.error,
        });
        await this._markMessageAsError(localResult.value);
      } else {
        this._trackPendingAck(localResult.value);
      }
    } else {
      this.host.logger.error('Unable to insert message locally', {
        error: localResult.error,
      });
    }

    this._startWritingIndicator();
  }

  async sendVoiceMessage(e: CustomEvent) {
    const { message: voiceMessage } = e.detail as {
      message: ChatMessage;
      blob: Blob;
    };

    const localResult =
      await this.host.chatMessageRepository.insertChatMessage(voiceMessage);

    if (localResult.ok) {
      this.host.logger.debug('Voice message inserted locally');
      this.chatMessages = [localResult.value, ...this.chatMessages];
      this.host.requestUpdate();
      const yaloResult = await this.host.yaloMessageRepository.insertMessage(
        localResult.value
      );
      if (!yaloResult.ok) {
        this.host.logger.error('Unable to send voice message to Yalo', {
          error: yaloResult.error,
        });
        await this._markMessageAsError(localResult.value);
      } else {
        this._trackPendingAck(localResult.value);
      }
    } else {
      this.host.logger.error('Unable to insert voice message locally', {
        error: localResult.error,
      });
    }

    this._startWritingIndicator();
  }

  async sendAttachmentMessage(e: CustomEvent) {
    const { message: attachmentMessage } = e.detail as {
      message: ChatMessage;
      file: File;
    };

    const localResult =
      await this.host.chatMessageRepository.insertChatMessage(
        attachmentMessage
      );

    if (localResult.ok) {
      this.host.logger.debug('Attachment message inserted locally');
      this.chatMessages = [localResult.value, ...this.chatMessages];
      this.host.requestUpdate();
      const yaloResult = await this.host.yaloMessageRepository.insertMessage(
        localResult.value
      );
      if (!yaloResult.ok) {
        this.host.logger.error('Unable to send attachment message to Yalo', {
          error: yaloResult.error,
        });
        await this._markMessageAsError(localResult.value);
      } else {
        this._trackPendingAck(localResult.value);
      }
    } else {
      this.host.logger.error('Unable to insert attachment message locally', {
        error: localResult.error,
      });
    }

    this._startWritingIndicator();
  }

  async sendImageMessage(e: CustomEvent) {
    const { message: imageMessage } = e.detail as {
      message: ChatMessage;
      file: File;
    };

    const localResult =
      await this.host.chatMessageRepository.insertChatMessage(imageMessage);

    if (localResult.ok) {
      this.host.logger.debug('Image message inserted locally');
      this.chatMessages = [localResult.value, ...this.chatMessages];
      this.host.requestUpdate();
      const yaloResult = await this.host.yaloMessageRepository.insertMessage(
        localResult.value
      );
      if (!yaloResult.ok) {
        this.host.logger.error('Unable to send image message to Yalo', {
          error: yaloResult.error,
        });
        await this._markMessageAsError(localResult.value);
      } else {
        this._trackPendingAck(localResult.value);
      }
    } else {
      this.host.logger.error('Unable to insert image message locally', {
        error: localResult.error,
      });
    }

    this._startWritingIndicator();
  }

  async retryMessage(e: CustomEvent) {
    const message = e.detail as ChatMessage;
    if (message.id === undefined) return;

    const retrying = new ChatMessage({ ...message, status: 'IN_PROGRESS' });
    const localResult =
      await this.host.chatMessageRepository.replaceChatMessage(retrying);
    if (!localResult.ok) {
      this.host.logger.error('Unable to update message for retry', {
        error: localResult.error,
      });
      return;
    }

    const index = this.chatMessages.findIndex((m) => m.id === retrying.id);
    if (index !== -1) {
      this.chatMessages = [...this.chatMessages];
      this.chatMessages[index] = retrying;
      this.host.requestUpdate();
    }

    const yaloResult =
      await this.host.yaloMessageRepository.insertMessage(retrying);
    if (!yaloResult.ok) {
      this.host.logger.error('Unable to retry sending message to Yalo', {
        error: yaloResult.error,
      });
      await this._markMessageAsError(retrying);
    } else {
      this._trackPendingAck(retrying);
    }
  }

  // Sends the cart update through the registered updateCartProduct command
  // when present, waiting for it to settle, and through the repository
  // otherwise. Returns whether the update went through.
  private async _sendCartProductUpdate(product: Product): Promise<boolean> {
    const subunits =
      product.subunitsAdded > 0 ? product.subunitsAdded : undefined;
    const payload = {
      sku: product.sku,
      units: product.unitsAdded,
      subunits,
    };

    const updateCartProduct = this.host.commands.get('updateCartProduct') as
      | ChatCommandCallback
      | undefined;
    if (updateCartProduct) {
      this.host.logger.debug('Executing updateCartProduct command', payload);
      try {
        await updateCartProduct(payload);
        return true;
      } catch (error) {
        this.host.logger.error('updateCartProduct command failed', { error });
        return false;
      }
    }

    this.host.logger.debug('Sending updateCartProduct to repository', payload);
    const sendResult = await this.host.yaloMessageRepository.updateCartProduct(
      product.sku,
      product.unitsAdded,
      subunits
    );
    if (!sendResult.ok) {
      this.host.logger.error('Unable to send updateCartProduct', {
        error: sendResult.error,
      });
      return false;
    }
    return true;
  }

  async markProductAddedToCart(e: CustomEvent): Promise<boolean> {
    const { messageId, sku } = e.detail as AddToCart;

    const message = this.chatMessages.find((m) => m.id === messageId);
    if (!message) {
      return false;
    }
    const productIndex = message.products.findIndex((p) => p.sku === sku);
    if (productIndex === -1) {
      return false;
    }
    const product = message.products[productIndex];

    const sent = await this._sendCartProductUpdate(product);
    if (!sent) {
      return false;
    }

    const updatedProducts = [...message.products];
    updatedProducts[productIndex] = new Product({ ...product, inCart: true });
    const updatedMessage = new ChatMessage({
      ...message,
      products: updatedProducts,
    });

    const result =
      await this.host.chatMessageRepository.replaceChatMessage(updatedMessage);
    if (!result.ok) {
      this.host.logger.error('Unable to persist cart state', {
        error: result.error,
      });
    }

    const messageIndex = this.chatMessages.findIndex((m) => m.id === messageId);
    if (messageIndex !== -1) {
      this.chatMessages = [...this.chatMessages];
      this.chatMessages[messageIndex] = updatedMessage;
      this.host.requestUpdate();
    }
    return true;
  }

  // Runs the host's registered goToCart command so it can navigate the user
  // to its cart. There is no remote fallback: navigation only makes sense on
  // the host side, so an unregistered command is a no-op with a warning.
  goToCart() {
    const goToCart = this.host.commands.get('goToCart') as
      | ChatCommandCallback
      | undefined;
    if (!goToCart) {
      this.host.logger.warn('No goToCart command registered');
      return;
    }
    this.host.logger.debug('Executing goToCart command');
    goToCart(undefined);
  }

  async markProductConfirmationClicked(e: CustomEvent): Promise<boolean> {
    const { message } = e.detail as ProductConfirmationClicked;
    if (message.id === undefined) {
      return false;
    }
    if (message.status === 'CLICKED') {
      return false;
    }

    const product = message.products[0];
    if (product) {
      const sent = await this._sendCartProductUpdate(product);
      if (!sent) {
        return false;
      }
    }

    const clicked = new ChatMessage({ ...message, status: 'CLICKED' });
    const result =
      await this.host.chatMessageRepository.replaceChatMessage(clicked);
    if (!result.ok) {
      this.host.logger.error('Unable to persist clicked status locally', {
        error: result.error,
      });
    }

    const index = this.chatMessages.findIndex((m) => m.id === clicked.id);
    if (index !== -1) {
      this.chatMessages = [...this.chatMessages];
      this.chatMessages[index] = clicked;
      this.host.requestUpdate();
    }
    return true;
  }

  // Shows the new rating right away and puts the previous one back when the
  // channel cannot be reached, unless the user has rated again meanwhile.
  async sendMessageFeedback(e: CustomEvent): Promise<void> {
    const { message, feedback } = e.detail as MessageFeedbackChanged;
    if (message.id === undefined || message.wiId === undefined) {
      return;
    }
    const previous = message.feedback;
    await this._setMessageFeedback(message.id, feedback);

    const result = await this.host.yaloMessageRepository.sendMessageFeedback(
      message.wiId,
      feedback
    );
    if (result.ok) {
      return;
    }
    this.host.logger.error('Unable to send message feedback', {
      error: result.error,
    });
    const current = this.chatMessages.find((m) => m.id === message.id);
    if (current?.feedback !== feedback) {
      return;
    }
    await this._setMessageFeedback(message.id, previous);
  }

  private async _setMessageFeedback(
    id: number,
    feedback: ChatMessage['feedback']
  ): Promise<void> {
    const index = this.chatMessages.findIndex((m) => m.id === id);
    if (index === -1) {
      return;
    }
    const updated = new ChatMessage({ ...this.chatMessages[index], feedback });
    this.chatMessages = [...this.chatMessages];
    this.chatMessages[index] = updated;
    this.host.requestUpdate();

    const result =
      await this.host.chatMessageRepository.replaceChatMessage(updated);
    if (!result.ok) {
      this.host.logger.error('Unable to persist message feedback locally', {
        error: result.error,
      });
    }
  }

  // Remembers the postback button the person clicked last so it stays
  // highlighted, also after a reload.
  async selectMessageButton(e: CustomEvent): Promise<void> {
    const { message, button, cardIndex } = e.detail as MessageButtonSelected;
    if (message.id === undefined) {
      return;
    }
    const index = this.chatMessages.findIndex((m) => m.id === message.id);
    if (index === -1) {
      return;
    }
    const current = this.chatMessages[index];
    const updated =
      cardIndex === undefined
        ? this._selectButton(current, button)
        : this._selectCarouselButton(current, cardIndex, button);
    if (!updated) {
      return;
    }
    this.chatMessages = [...this.chatMessages];
    this.chatMessages[index] = updated;
    this.host.requestUpdate();

    const result =
      await this.host.chatMessageRepository.replaceChatMessage(updated);
    if (!result.ok) {
      this.host.logger.error('Unable to persist selected button locally', {
        error: result.error,
      });
    }
  }

  // The message with the button selected, or undefined when the button is
  // not on it or is already the selected one.
  private _selectButton(
    message: ChatMessage,
    button: MessageButton
  ): ChatMessage | undefined {
    const position = message.buttons.indexOf(button);
    if (position === -1) {
      return undefined;
    }
    const unchanged = message.buttons.every(
      (b, i) => (b.selected === true) === (i === position)
    );
    if (unchanged) {
      return undefined;
    }
    return new ChatMessage({
      ...message,
      buttons: message.buttons.map((b, i) => ({
        ...b,
        selected: i === position,
      })),
    });
  }

  // Same as _selectButton for a carousel card. Only one button across all
  // cards stays selected, since cards often repeat the same label.
  private _selectCarouselButton(
    message: ChatMessage,
    cardIndex: number,
    button: MessageButton
  ): ChatMessage | undefined {
    const position =
      message.carouselItems[cardIndex]?.buttons.indexOf(button) ?? -1;
    if (position === -1) {
      return undefined;
    }
    const isSelected = (card: number, i: number) =>
      card === cardIndex && i === position;
    const unchanged = message.carouselItems.every((item, card) =>
      item.buttons.every(
        (b, i) => (b.selected === true) === isSelected(card, i)
      )
    );
    if (unchanged) {
      return undefined;
    }
    return new ChatMessage({
      ...message,
      carouselItems: message.carouselItems.map((item, card) => ({
        ...item,
        buttons: item.buttons.map((b, i) => ({
          ...b,
          selected: isSelected(card, i),
        })),
      })),
    });
  }

  private async _setMessageStatus(
    message: ChatMessage,
    status: ChatMessage['status']
  ): Promise<void> {
    const updated = new ChatMessage({ ...message, status });
    const result =
      await this.host.chatMessageRepository.replaceChatMessage(updated);
    if (!result.ok) {
      this.host.logger.error('Unable to persist message status locally', {
        error: result.error,
        status,
      });
      return;
    }
    const index = this.chatMessages.findIndex((m) => m.id === updated.id);
    if (index === -1) return;
    this.chatMessages = [...this.chatMessages];
    this.chatMessages[index] = updated;
    this.host.requestUpdate();
  }

  private _markMessageAsError(message: ChatMessage): Promise<void> {
    return this._setMessageStatus(message, 'ERROR');
  }

  private _trackPendingAck(message: ChatMessage): void {
    if (message.id === undefined) {
      return;
    }
    const correlationId = String(message.id);
    const existing = this._pendingAckTimers.get(correlationId);
    if (existing) {
      clearTimeout(existing);
    }
    const timer = setTimeout(() => {
      this._pendingAckTimers.delete(correlationId);
      const current = this.chatMessages.find((m) => m.id === message.id);
      if (!current || current.status === 'ERROR') {
        return;
      }
      this.host.logger.error('Message ack timed out', { correlationId });
      void this._markMessageAsError(current);
    }, this._messageAckTimeoutMs);
    this._pendingAckTimers.set(correlationId, timer);
  }

  private async _handleMessageAck(ack: SdkMessageAck): Promise<void> {
    const correlationId = ack.correlationId;
    const timer = this._pendingAckTimers.get(correlationId);
    if (timer) {
      clearTimeout(timer);
      this._pendingAckTimers.delete(correlationId);
    }
    const messageId = Number(correlationId);
    if (Number.isNaN(messageId)) {
      return;
    }
    const message = this.chatMessages.find((m) => m.id === messageId);
    if (!message || message.status !== 'ERROR') {
      return;
    }
    await this._setMessageStatus(message, 'IN_PROGRESS');
  }

  async updateProductQuantity(e: CustomEvent) {
    const { messageId, sku, unitType, value } = e.detail as ChangeQuantity;

    const messageIndex = this.chatMessages.findIndex((m) => m.id === messageId);
    if (messageIndex === -1) return;

    const message = this.chatMessages[messageIndex];
    const productIndex = message.products.findIndex((p) => p.sku === sku);
    const product = message.products[productIndex];

    const updatedProducts = [...message.products];
    if (unitType === 'unit') {
      updatedProducts[productIndex] = new Product({
        ...product,
        unitsAdded: Math.max(value, 0),
      });
    } else {
      const subunitsAdded = Math.max(value, 0);
      const extraUnits = Math.floor(subunitsAdded / product.subunits);
      const subunitsMod = subunitsAdded % product.subunits;
      updatedProducts[productIndex] = new Product({
        ...product,
        unitsAdded: product.unitsAdded + extraUnits,
        subunitsAdded: subunitsMod,
      });
    }

    const updatedMessage = new ChatMessage({
      ...message,
      products: updatedProducts,
    });

    const result =
      await this.host.chatMessageRepository.replaceChatMessage(updatedMessage);
    if (!result.ok) {
      this.host.logger.error('Unable to update product quantity', {
        error: result.error,
      });
      return;
    }

    this.chatMessages = [...this.chatMessages];
    this.chatMessages[messageIndex] = updatedMessage;
    this.host.requestUpdate();
  }

  async fetchNextPage() {
    if (this.pageInfo?.nextCursor) {
      this.host.logger.debug('Fetching next messages');
      this.isLoadingMessages = true;
      this.host.requestUpdate();
      const pages =
        await this.host.chatMessageRepository.getChatMessagePageDesc(
          this.pageInfo?.nextCursor,
          this._messagePageSize
        );

      if (pages.ok) {
        this.chatMessages = [...this.chatMessages, ...pages.value.data];
        this.pageInfo = pages.value.pageInfo;
        this.host.logger.debug('Messages fetched successfully');
      } else {
        this.host.logger.error('Unable to fetch next message page');
      }
      this.isLoadingMessages = false;
      this.host.requestUpdate();
    }
  }

  onMessageReceived = async (
    event: ChatMessage[] | SdkMessageAck | SdkMessage
  ) => {
    if (Array.isArray(event)) {
      await this._handleChatMessages(event);
      return;
    }
    if ('type' in event) {
      await this._handleMessageAck(event);
      return;
    }
    await this._handleChannelCommand(event);
  };

  private async _handleChannelCommand(message: SdkMessage): Promise<void> {
    if (message.getCartRequest) {
      await this._handleGetCartCommand(
        message.correlationId,
        message.getCartRequest
      );
      return;
    }
    if (message.updateCartProductRequest) {
      await this._handleUpdateCartProductCommand(
        message.correlationId,
        message.updateCartProductRequest
      );
      return;
    }
    if (message.customCommandRequest) {
      await this._handleCustomCommand(
        message.correlationId,
        message.customCommandRequest
      );
      return;
    }
    this.host.logger.warn('Received unsupported channel command', {
      correlationId: message.correlationId,
    });
  }

  private async _handleUpdateCartProductCommand(
    correlationId: string,
    request: UpdateCartProductRequest
  ): Promise<void> {
    const handler = this.host.commands.get('updateCartProduct') as
      | ChatCommandCallback
      | undefined;
    if (!handler) {
      this.host.logger.warn('Received unregistered command', {
        commandId: 'updateCartProduct',
      });
      return;
    }

    try {
      await handler(request);
    } catch (error) {
      this.host.logger.error('Command handler threw', {
        error,
        commandId: 'updateCartProduct',
      });
      await this._sendUpdateCartProductResponse(correlationId, 'error');
      return;
    }

    await this._sendUpdateCartProductResponse(correlationId, 'success');
  }

  private async _sendUpdateCartProductResponse(
    correlationId: string,
    status: 'success' | 'error'
  ): Promise<void> {
    const response =
      await this.host.yaloMessageRepository.sendUpdateCartProductResponse(
        correlationId,
        status
      );
    if (!response.ok) {
      this.host.logger.error('Unable to send update cart product response', {
        error: response.error,
        correlationId,
      });
    }
  }

  private async _handleGetCartCommand(
    correlationId: string,
    request: GetCartRequest
  ): Promise<void> {
    const handler = this.host.commands.get('getCart') as
      | GetCartHandler
      | undefined;
    if (!handler) {
      this.host.logger.warn('Received unregistered command', {
        commandId: 'getCart',
      });
      return;
    }

    let result: GetCartResult;
    try {
      result = await handler(request);
    } catch (error) {
      this.host.logger.error('Command handler threw', {
        error,
        commandId: 'getCart',
      });
      await this._sendGetCartResponse(correlationId, 'error');
      return;
    }

    await this._sendGetCartResponse(correlationId, 'success', result);
  }

  private async _sendGetCartResponse(
    correlationId: string,
    status: 'success' | 'error',
    result?: GetCartResult
  ): Promise<void> {
    const response = await this.host.yaloMessageRepository.sendGetCartResponse(
      correlationId,
      status,
      result?.products ?? [],
      result?.pageInfo
    );
    if (!response.ok) {
      this.host.logger.error('Unable to send get cart response', {
        error: response.error,
        correlationId,
      });
    }
  }

  private async _handleCustomCommand(
    correlationId: string,
    request: CustomCommandRequest
  ): Promise<void> {
    const handler = this.host.commands.get(request.commandId) as
      | CustomCommandHandler
      | undefined;
    if (!handler) {
      this.host.logger.warn('Received unregistered command', {
        commandId: request.commandId,
      });
      return;
    }

    let payload: string;
    try {
      payload = (await handler(request.payload)) ?? '';
    } catch (error) {
      this.host.logger.error('Command handler threw', {
        error,
        commandId: request.commandId,
      });
      await this._sendCustomCommandResponse(correlationId, 'error', '');
      return;
    }

    await this._sendCustomCommandResponse(correlationId, 'success', payload);
  }

  private async _sendCustomCommandResponse(
    correlationId: string,
    status: 'success' | 'error',
    payload: string
  ): Promise<void> {
    const result =
      await this.host.yaloMessageRepository.sendCustomCommandResponse(
        correlationId,
        status,
        payload
      );
    if (!result.ok) {
      this.host.logger.error('Unable to send custom command response', {
        error: result.error,
        correlationId,
      });
    }
  }

  private async _handleChatMessages(
    chatMessages: ChatMessage[]
  ): Promise<void> {
    clearTimeout(this._writingTimeout);
    this.isWriting = false;
    this.host.logger.debug(`Received ${chatMessages.length} messages`);

    const statusMessages = chatMessages.filter((m) => m.type === 'chat-status');
    const regularMessages = chatMessages.filter(
      (m) => m.type !== 'chat-status'
    );

    if (statusMessages.length > 0) {
      this.chatStatusText = statusMessages[statusMessages.length - 1].content;
      this.host.requestUpdate();
    }

    if (regularMessages.length === 0) return;

    const results = await Promise.all(
      regularMessages.map((message) =>
        this.host.chatMessageRepository.insertChatMessage(message)
      )
    );

    const insertedMessages = results
      .filter((result) => result.ok)
      .map((result) => result.value);
    if (insertedMessages.length > 0) {
      this.chatMessages = [...insertedMessages, ...this.chatMessages];
      this.host.requestUpdate();
    }
  }

  hostDisconnected() {
    YaloChatWindowController._controllers.delete(this);
    this._isReady = false;
    this._resolveConnected(false);
    this._connected = this._newConnected();
    this._pendingUserTexts = [];
    clearTimeout(this._writingTimeout);
    for (const timer of this._pendingAckTimers.values()) {
      clearTimeout(timer);
    }
    this._pendingAckTimers.clear();
    window.removeEventListener('pagehide', this._handleEphemeralPageHide);
    document.removeEventListener(
      'visibilitychange',
      this._handleVisibilityChange
    );
    this.host.yaloMessageRepository.unsubscribeMessages();
    if (this.host.config.sessionMode === 'ephemeral') {
      this._disposeEphemeralSession();
      return;
    }
    this.host.chatMessageRepository.dispose();
  }
}
