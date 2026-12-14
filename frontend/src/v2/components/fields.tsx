import { type InputHTMLAttributes, type ReactNode, type SelectHTMLAttributes, type TextareaHTMLAttributes, useId } from 'react';

interface FieldProps {
  label: string;
  error?: string | null | undefined;
  hint?: ReactNode;
}

function describedBy(hintId: string, errorId: string, hint: unknown, error: unknown): string | undefined {
  const ids = [hint ? hintId : null, error ? errorId : null].filter(Boolean);
  return ids.length === 0 ? undefined : ids.join(' ');
}

/** A labelled text input; its error is shown next to it and announced with it. */
export function TextField({ label, error, hint, id, ...input }: FieldProps & InputHTMLAttributes<HTMLInputElement>) {
  const generated = useId();
  const inputId = id ?? generated;
  return (
    <div className="do-field">
      <label htmlFor={inputId}>{label}</label>
      {hint !== undefined && (
        <p id={`${inputId}-hint`} className="do-field__hint">
          {hint}
        </p>
      )}
      <input
        id={inputId}
        className="do-input"
        aria-invalid={error ? true : undefined}
        aria-describedby={describedBy(`${inputId}-hint`, `${inputId}-error`, hint, error)}
        {...input}
      />
      {error && (
        <p id={`${inputId}-error`} className="do-field__error">
          {error}
        </p>
      )}
    </div>
  );
}

/** A labelled multi-line text input in a fixed-width font (definitions, JSON values). */
export function TextAreaField({ label, error, hint, id, ...area }: FieldProps & TextareaHTMLAttributes<HTMLTextAreaElement>) {
  const generated = useId();
  const areaId = id ?? generated;
  return (
    <div className="do-field">
      <label htmlFor={areaId}>{label}</label>
      {hint !== undefined && (
        <p id={`${areaId}-hint`} className="do-field__hint">
          {hint}
        </p>
      )}
      <textarea
        id={areaId}
        className="do-input do-input--code"
        spellCheck={false}
        aria-invalid={error ? true : undefined}
        aria-describedby={describedBy(`${areaId}-hint`, `${areaId}-error`, hint, error)}
        {...area}
      />
      {error && (
        <p id={`${areaId}-error`} className="do-field__error">
          {error}
        </p>
      )}
    </div>
  );
}

export interface Option {
  value: string;
  label: string;
}

/** A labelled native select. */
export function SelectField({
  label,
  error,
  hint,
  id,
  options,
  ...select
}: FieldProps & { options: readonly Option[] } & SelectHTMLAttributes<HTMLSelectElement>) {
  const generated = useId();
  const selectId = id ?? generated;
  return (
    <div className="do-field">
      <label htmlFor={selectId}>{label}</label>
      <select
        id={selectId}
        className="do-input"
        aria-invalid={error ? true : undefined}
        aria-describedby={describedBy(`${selectId}-hint`, `${selectId}-error`, hint, error)}
        {...select}
      >
        {options.map((option) => (
          <option key={option.value} value={option.value}>
            {option.label}
          </option>
        ))}
      </select>
      {hint !== undefined && (
        <p id={`${selectId}-hint`} className="do-field__hint">
          {hint}
        </p>
      )}
      {error && (
        <p id={`${selectId}-error`} className="do-field__error">
          {error}
        </p>
      )}
    </div>
  );
}

/** A labelled checkbox. */
export function Checkbox({ label, id, ...input }: { label: string } & InputHTMLAttributes<HTMLInputElement>) {
  const generated = useId();
  const inputId = id ?? generated;
  return (
    <div className="do-checkbox">
      <input id={inputId} type="checkbox" {...input} />
      <label htmlFor={inputId}>{label}</label>
    </div>
  );
}
