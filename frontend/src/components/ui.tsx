import { useId, useRef, useEffect, type ReactNode } from 'react';
import type { Page } from '../api/types';

export function Notice({ children, error = false }: { children: ReactNode; error?: boolean }) {
  return (
    <div className={`notice ${error ? 'error' : ''}`} role={error ? 'alert' : 'status'}>
      {children}
    </div>
  );
}
export function Failure({ error }: { error: unknown }) {
  return (
    <Notice error>
      {error instanceof Error ? error.message : 'Something went wrong. Please try again.'}
    </Notice>
  );
}
export function Empty({ title, children }: { title: string; children: ReactNode }) {
  return (
    <div className="empty">
      <span className="eyebrow">CommerceCore</span>
      <h2>{title}</h2>
      <p>{children}</p>
    </div>
  );
}
export function Field({
  label,
  children,
  hint,
}: {
  label: string;
  children: ReactNode;
  hint?: string;
}) {
  return (
    <label className="field">
      <span>{label}</span>
      {children}
      {hint && <small>{hint}</small>}
    </label>
  );
}
export function Pagination({
  page,
  change,
}: {
  page: Page<unknown>;
  change: (page: number) => void;
}) {
  return (
    <nav className="pagination" aria-label="Pagination">
      <span>
        {page.totalElements} {page.totalElements === 1 ? 'item' : 'items'} · Page {page.page + 1} of{' '}
        {Math.max(1, page.totalPages)}
      </span>
      <div>
        <button
          className="button secondary"
          disabled={page.page === 0}
          onClick={() => change(page.page - 1)}
        >
          Previous
        </button>
        <button
          className="button secondary"
          disabled={page.page + 1 >= page.totalPages}
          onClick={() => change(page.page + 1)}
        >
          Next
        </button>
      </div>
    </nav>
  );
}
export function ProductArt({ name, compact = false }: { name: string; compact?: boolean }) {
  return (
    <div
      className={`product-art ${compact ? 'compact' : ''}`}
      role="img"
      aria-label={`No product image available for ${name}`}
    >
      <span className="art-orbit" aria-hidden="true" />
      <span className="art-monogram" aria-hidden="true">
        cc<span>—</span>
      </span>
      {!compact && (
        <span className="art-caption">
          CommerceCore <span>Image not available</span>
        </span>
      )}
    </div>
  );
}
export function Modal({
  title,
  children,
  close,
}: {
  title: string;
  children: ReactNode;
  close: () => void;
}) {
  const ref = useRef<HTMLDialogElement>(null);
  const id = useId();
  useEffect(() => {
    const dialog = ref.current;
    const prior = document.activeElement;
    dialog?.showModal();
    return () => {
      dialog?.close();
      if (prior instanceof HTMLElement) prior.focus();
    };
  }, []);
  return (
    <dialog
      ref={ref}
      aria-labelledby={id}
      onCancel={(event) => {
        event.preventDefault();
        close();
      }}
    >
      <div className="modal-heading">
        <h2 id={id}>{title}</h2>
        <button className="icon-button" onClick={close} aria-label="Close dialog">
          ×
        </button>
      </div>
      {children}
    </dialog>
  );
}
