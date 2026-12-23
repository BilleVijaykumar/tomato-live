"use client";

import { useEffect, useRef, useState } from "react";
import { AnimatePresence, motion } from "framer-motion";
import {
  AlertTriangle,
  Bot,
  CheckCircle2,
  Loader2,
  Send,
  Sparkles,
  Wrench,
  X,
} from "lucide-react";
import { api, ApiError } from "@/lib/api";
import { getTrackedOrderIds } from "@/lib/order-store";
import type { SupportAskResponse } from "@/lib/types";
import { cn, formatDelayReason, formatShortId } from "@/lib/utils";
import { useAuth } from "@/components/providers/auth-provider";

interface ChatMessage {
  id: string;
  role: "user" | "assistant";
  content: string;
  meta?: SupportAskResponse;
  error?: boolean;
}

const QUICK_PROMPTS = [
  "Where is my order?",
  "Why is my order late?",
  "What is my current delivery status?",
];

export function AiAssistantWidget() {
  const { user } = useAuth();
  const [open, setOpen] = useState(false);
  const [orderId, setOrderId] = useState("");
  const [input, setInput] = useState("");
  const [sending, setSending] = useState(false);
  const [recentIds, setRecentIds] = useState<string[]>([]);
  const [messages, setMessages] = useState<ChatMessage[]>([
    {
      id: "welcome",
      role: "assistant",
      content:
        "Hi! I'm Tomato AI Assistant. Every answer I give is grounded in live backend order, rider location, and dispatch data — never guessed. Share an Order ID and ask a question!",
    },
  ]);
  const scrollRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (open) {
      const ids = getTrackedOrderIds();
      setRecentIds(ids);
      if (!orderId && ids.length > 0) setOrderId(ids[0]);
    }
  }, [open, orderId]);

  useEffect(() => {
    scrollRef.current?.scrollTo({ top: scrollRef.current.scrollHeight, behavior: "smooth" });
  }, [messages, sending]);

  async function sendQuestion(questionText?: string) {
    const question = (questionText ?? input).trim();
    if (!question || sending) return;

    if (!user) {
      setMessages((prev) => [
        ...prev,
        { id: `u-${Date.now()}`, role: "user", content: question },
        {
          id: `a-${Date.now()}`,
          role: "assistant",
          content: "Please sign in first so I can securely look up your order via POST /api/support/ask.",
          error: true,
        },
      ]);
      setInput("");
      return;
    }

    const userMsg: ChatMessage = { id: `u-${Date.now()}`, role: "user", content: question };
    setMessages((prev) => [...prev, userMsg]);
    setInput("");
    setSending(true);

    try {
      const res = await api.support.ask({
        order_id: orderId.trim() || null,
        question,
      });
      setMessages((prev) => [
        ...prev,
        {
          id: `a-${Date.now()}`,
          role: "assistant",
          content: res.answer,
          meta: res,
        },
      ]);
    } catch (err) {
      const msg =
        err instanceof ApiError
          ? err.message
          : "Unable to reach Tomato AI Assistant right now.";
      setMessages((prev) => [
        ...prev,
        { id: `e-${Date.now()}`, role: "assistant", content: msg, error: true },
      ]);
    } finally {
      setSending(false);
    }
  }

  return (
    <>
      {/* Floating Trigger */}
      <motion.button
        type="button"
        onClick={() => setOpen((o) => !o)}
        whileHover={{ scale: 1.04 }}
        whileTap={{ scale: 0.96 }}
        className="fixed bottom-5 right-5 z-50 flex items-center gap-2.5 rounded-full bg-[#171717] px-4 py-3 text-sm font-semibold text-white shadow-[0_12px_32px_rgba(0,0,0,0.28)] ring-1 ring-white/10 transition hover:bg-[#262626] cursor-pointer"
        aria-label="Open Tomato AI Assistant"
      >
        <span className="flex h-7 w-7 items-center justify-center rounded-full bg-[#f04438]">
          {open ? <X className="h-4 w-4 text-white" /> : <Sparkles className="h-4 w-4 text-white" />}
        </span>
        <span className="hidden sm:inline">{open ? "Close Assistant" : "Tomato AI Assistant"}</span>
      </motion.button>

      {/* Drawer Panel */}
      <AnimatePresence>
        {open && (
          <motion.div
            initial={{ opacity: 0, y: 20, scale: 0.96 }}
            animate={{ opacity: 1, y: 0, scale: 1 }}
            exit={{ opacity: 0, y: 16, scale: 0.96 }}
            transition={{ duration: 0.22 }}
            className="fixed bottom-20 right-5 z-50 flex h-[540px] w-[calc(100vw-2.5rem)] max-w-[390px] flex-col overflow-hidden rounded-3xl border border-black/[0.08] bg-white shadow-[0_24px_60px_rgba(0,0,0,0.2)]"
          >
            {/* Header */}
            <div className="flex items-center justify-between bg-[#171717] px-5 py-4 text-white">
              <div className="flex items-center gap-3">
                <span className="flex h-9 w-9 items-center justify-center rounded-2xl bg-[#f04438]">
                  <Bot className="h-5 w-5" />
                </span>
                <div>
                  <h3 className="font-display text-sm font-bold leading-tight">
                    Tomato AI Assistant
                  </h3>
                  <p className="flex items-center gap-1 text-[11px] text-emerald-400">
                    <span className="h-1.5 w-1.5 rounded-full bg-emerald-400" />
                    Grounded in live order tools
                  </p>
                </div>
              </div>
              <button
                type="button"
                onClick={() => setOpen(false)}
                className="rounded-xl p-1.5 text-neutral-400 hover:bg-white/10 hover:text-white cursor-pointer"
                aria-label="Close chat"
              >
                <X className="h-4 w-4" />
              </button>
            </div>

            {/* Order ID bar */}
            <div className="border-b border-neutral-100 bg-[#fafaf8] px-4 py-2.5">
              <label className="text-[10px] font-semibold uppercase tracking-wider text-neutral-400">
                Order ID (optional)
              </label>
              <div className="mt-1 flex gap-1.5">
                <input
                  value={orderId}
                  onChange={(e) => setOrderId(e.target.value)}
                  placeholder="Paste UUID..."
                  className="h-8 w-full rounded-lg border border-neutral-200 bg-white px-2.5 text-xs font-mono text-[#171717] focus:border-[#f04438] focus:outline-none"
                />
                {recentIds.length > 0 && (
                  <select
                    value={recentIds.includes(orderId) ? orderId : ""}
                    onChange={(e) => setOrderId(e.target.value)}
                    className="h-8 rounded-lg border border-neutral-200 bg-white px-2 text-[11px] text-neutral-700 focus:outline-none"
                    aria-label="Select recent order"
                  >
                    <option value="">Recent</option>
                    {recentIds.slice(0, 6).map((id) => (
                      <option key={id} value={id}>
                        {formatShortId(id)}
                      </option>
                    ))}
                  </select>
                )}
              </div>
            </div>

            {/* Messages */}
            <div ref={scrollRef} className="flex-1 space-y-3 overflow-y-auto px-4 py-4">
              {messages.map((msg) => (
                <div
                  key={msg.id}
                  className={cn(
                    "flex flex-col",
                    msg.role === "user" ? "items-end" : "items-start"
                  )}
                >
                  <div
                    className={cn(
                      "max-w-[88%] rounded-2xl px-3.5 py-2.5 text-xs leading-relaxed",
                      msg.role === "user"
                        ? "bg-[#f04438] text-white rounded-br-sm"
                        : msg.error
                        ? "bg-red-50 text-red-700 border border-red-200 rounded-bl-sm"
                        : "bg-neutral-100 text-[#171717] rounded-bl-sm"
                    )}
                  >
                    <p>{msg.content}</p>
                    {msg.meta && (
                      <div className="mt-2.5 space-y-1.5 border-t border-black/[0.06] pt-2 text-[10px]">
                        <div className="flex flex-wrap gap-1.5">
                          {msg.meta.grounded && (
                            <span className="inline-flex items-center gap-1 rounded-full bg-emerald-50 px-2 py-0.5 font-semibold text-emerald-700">
                              <CheckCircle2 className="h-3 w-3" /> Grounded
                            </span>
                          )}
                          {msg.meta.status && (
                            <span className="rounded-full bg-white px-2 py-0.5 font-semibold text-neutral-700 border border-neutral-200">
                              {msg.meta.status}
                            </span>
                          )}
                          {msg.meta.delay_reason && msg.meta.delay_reason !== "NONE" && (
                            <span className="inline-flex items-center gap-1 rounded-full bg-amber-50 px-2 py-0.5 font-semibold text-amber-700">
                              <AlertTriangle className="h-3 w-3" />
                              {formatDelayReason(msg.meta.delay_reason)}
                            </span>
                          )}
                          {typeof msg.meta.eta_minutes === "number" && (
                            <span className="rounded-full bg-white px-2 py-0.5 font-semibold text-[#f04438] border border-red-100">
                              ETA {msg.meta.eta_minutes}m
                            </span>
                          )}
                        </div>
                        {msg.meta.tools_used && msg.meta.tools_used.length > 0 && (
                          <p className="flex items-center gap-1 text-neutral-500">
                            <Wrench className="h-2.5 w-2.5" />
                            Tools: {msg.meta.tools_used.join(", ")}
                          </p>
                        )}
                      </div>
                    )}
                  </div>
                </div>
              ))}
              {sending && (
                <div className="flex items-center gap-2 text-xs text-neutral-500">
                  <Loader2 className="h-3.5 w-3.5 animate-spin text-[#f04438]" />
                  Checking live backend order tools...
                </div>
              )}
            </div>

            {/* Quick Prompts */}
            <div className="flex gap-1.5 overflow-x-auto border-t border-neutral-100 px-3 py-2 no-scrollbar">
              {QUICK_PROMPTS.map((q) => (
                <button
                  key={q}
                  type="button"
                  onClick={() => void sendQuestion(q)}
                  className="shrink-0 rounded-full border border-neutral-200 bg-[#fafaf8] px-3 py-1 text-[11px] font-medium text-neutral-700 transition hover:border-[#f04438]/40 hover:bg-[#fef3f2] hover:text-[#d92d20] cursor-pointer"
                >
                  {q}
                </button>
              ))}
            </div>

            {/* Input */}
            <form
              onSubmit={(e) => {
                e.preventDefault();
                void sendQuestion();
              }}
              className="flex items-center gap-2 border-t border-neutral-100 bg-white px-3 py-3"
            >
              <input
                value={input}
                onChange={(e) => setInput(e.target.value)}
                placeholder="Ask about your order..."
                className="h-10 flex-1 rounded-xl border border-neutral-200 bg-[#fafaf8] px-3 text-xs text-[#171717] focus:border-[#f04438] focus:bg-white focus:outline-none"
              />
              <button
                type="submit"
                disabled={sending || !input.trim()}
                className="flex h-10 w-10 items-center justify-center rounded-xl bg-[#f04438] text-white transition hover:bg-[#d92d20] disabled:opacity-50 cursor-pointer"
                aria-label="Send message"
              >
                <Send className="h-4 w-4" />
              </button>
            </form>
          </motion.div>
        )}
      </AnimatePresence>
    </>
  );
}
