import { apiClient } from '../api/client';
import type { SupportChatRequest, SupportChatResponse } from '../api/types';

export interface SupportAskRequest {
  question: string;
  orderId?: string | null;
  conversationId?: string | null;
}

export interface SupportAskResponse {
  conversationId: string;
  answer: string;
  reply: string;
  toolsUsed: string[];
  timestamp: string;
}

export const supportService = {
  sendMessage(request: SupportChatRequest, signal?: AbortSignal): Promise<SupportChatResponse> {
    return apiClient<SupportChatResponse>('/api/support/chat', {
      method: 'POST',
      body: request,
      signal,
    });
  },

  ask(request: SupportAskRequest, signal?: AbortSignal): Promise<SupportAskResponse> {
    return apiClient<SupportAskResponse>('/api/support/ask', {
      method: 'POST',
      body: request,
      signal,
    });
  },
};
