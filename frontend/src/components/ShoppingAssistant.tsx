import { useEffect, useRef, useState, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { askShoppingAssistant, type ShoppingReply } from '../api/shoppingAssistant';
import { money } from '../api/codec';
import { Failure } from './ui';

interface Turn {
  question: string;
  answer: ShoppingReply;
}

/** Mounted with the current account as its React key; conversation never enters persistent storage. */
export function ShoppingAssistant({ signedIn }: { signedIn: boolean }) {
  const [open, setOpen] = useState(false);
  const [message, setMessage] = useState('');
  const [turns, setTurns] = useState<Turn[]>([]);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const finished = (turns.at(-1)?.answer.context.turns ?? 0) >= 8;
  const pending = useRef<AbortController | null>(null);
  const input = useRef<HTMLTextAreaElement>(null);
  const entry = useRef<HTMLButtonElement>(null);
  const transcript = useRef<HTMLDivElement>(null);

  useEffect(() => () => pending.current?.abort(), []);
  useEffect(() => {
    if (open && !finished) input.current?.focus();
  }, [open, finished]);
  useEffect(() => {
    transcript.current?.scrollTo?.({ top: transcript.current.scrollHeight });
  }, [turns, busy]);

  function reset() {
    pending.current?.abort();
    pending.current = null;
    setBusy(false);
    setTurns([]);
    setMessage('');
    setError(null);
    input.current?.focus();
  }

  async function submit(event: FormEvent) {
    event.preventDefault();
    if (pending.current || !signedIn || !message.trim() || message.length > 1000 || finished)
      return;
    const controller = new AbortController();
    pending.current = controller;
    setBusy(true);
    setError(null);
    const question = message;
    try {
      const answer = await askShoppingAssistant(
        question,
        turns.at(-1)?.answer.context ?? null,
        controller.signal,
      );
      if (controller.signal.aborted || pending.current !== controller) return;
      setTurns((previous) => [...previous, { question, answer }]);
      setMessage((current) => (current === question ? '' : current));
    } catch (failure) {
      if (!controller.signal.aborted) setError(failure);
    } finally {
      if (pending.current === controller) {
        pending.current = null;
        setBusy(false);
      }
    }
  }

  function close() {
    setOpen(false);
    entry.current?.focus();
  }

  return (
    <div className="shopping-assistant">
      <button
        ref={entry}
        className="button assistant-entry"
        aria-expanded={open}
        aria-controls="shopping-assistant-panel"
        onClick={() => setOpen(!open)}
      >
        Shopping assistant <span aria-hidden="true">↗</span>
      </button>
      {open && (
        <aside
          id="shopping-assistant-panel"
          className="assistant-panel"
          aria-labelledby="assistant-title"
          onKeyDown={(event) => {
            if (event.key === 'Escape') close();
          }}
        >
          <header className="assistant-header">
            <div>
              <span className="eyebrow">CATALOG / AI</span>
              <h2 id="assistant-title">Find something considered.</h2>
            </div>
            <button
              className="button secondary"
              onClick={close}
              aria-label="Close shopping assistant"
            >
              Close
            </button>
          </header>
          <div
            ref={transcript}
            className="assistant-transcript"
            role="log"
            aria-label="Shopping conversation"
            aria-live="polite"
          >
            <p>Ask in English or Romanian. I can help find and compare real catalog products.</p>
            <p className="assistant-privacy">
              Messages and shopping preferences are sent to Google Gemini. Free Tier content may be
              used to improve Google's products. Do not include personal, account or payment
              details.
            </p>
            {turns.length === 0 && (
              <div className="assistant-examples">
                {['Caut o tastatură sub 300 RON', 'I need a wireless mouse under 150 RON'].map(
                  (example) => (
                    <button
                      key={example}
                      type="button"
                      onClick={() => {
                        setMessage(example);
                        input.current?.focus();
                      }}
                    >
                      {example}
                    </button>
                  ),
                )}
              </div>
            )}
            {turns.map(({ question, answer }, index) => (
              <section key={index} className="assistant-turn" aria-label={`Turn ${index + 1}`}>
                <p className="assistant-question">
                  <strong>You</strong>
                  <br />
                  {question}
                </p>
                <p>
                  <strong>Assistant</strong>
                  <br />
                  {answer.reply}
                </p>
                {answer.context.filters.maxPrice != null && answer.context.filters.currency && (
                  <p>
                    Budget ceiling:{' '}
                    {money(answer.context.filters.maxPrice, answer.context.filters.currency)}
                  </p>
                )}
                {answer.comparison && (
                  <p className="assistant-comparison">
                    {!answer.comparison.sameCurrency
                      ? 'Different currencies; no price conversion.'
                      : answer.comparison.samePrice
                        ? 'These products have the same price.'
                        : answer.comparison.cheaperProductId
                          ? `${answer.products.find((product) => product.id === answer.comparison?.cheaperProductId)?.name} has the lower current price.`
                          : 'Several products share the lowest current price.'}
                  </p>
                )}
                {answer.products.map((product, position) => (
                  <article className="assistant-product" key={product.id}>
                    <span className="eyebrow">
                      {answer.context.productIds.indexOf(product.id) + 1 || position + 1} /{' '}
                      {product.categoryName}
                    </span>
                    <Link to={`/products/${product.id}`}>{product.name}</Link>
                    <span>
                      {product.sku} · {money(product.price, product.currency)}
                    </span>
                    {product.description && <p>{product.description}</p>}
                  </article>
                ))}
              </section>
            ))}
            {busy && <p role="status">Reading your request and checking the catalog…</p>}
            {error != null && <Failure error={error} />}
          </div>
          {!signedIn ? (
            <p className="assistant-signin">
              <Link to="/account" onClick={close}>
                Sign in to use the assistant
              </Link>
              . You can still browse the collection.
            </p>
          ) : (
            <form onSubmit={submit} className="assistant-form">
              <label htmlFor="shopping-message">Your shopping question</label>
              <textarea
                ref={input}
                id="shopping-message"
                value={message}
                maxLength={1000}
                rows={2}
                disabled={finished}
                onChange={(event) => setMessage(event.target.value)}
                onKeyDown={(event) => {
                  if (event.key === 'Enter' && !event.shiftKey && !event.nativeEvent.isComposing) {
                    event.preventDefault();
                    event.currentTarget.form?.requestSubmit();
                  }
                }}
                aria-describedby="assistant-input-help"
              />
              <small id="assistant-input-help">Enter to send · Shift+Enter for a new line.</small>
              <div className="assistant-actions">
                <button className="button secondary" type="button" onClick={reset}>
                  Reset conversation
                </button>
                <button
                  className="button"
                  type="submit"
                  disabled={busy || !message.trim() || finished}
                >
                  Send
                </button>
              </div>
              <small>
                {finished
                  ? 'Eight turns reached. Reset to start a new conversation.'
                  : `${turns.length}/8 turns · Catalog prices remain authoritative.`}
              </small>
            </form>
          )}
        </aside>
      )}
    </div>
  );
}
