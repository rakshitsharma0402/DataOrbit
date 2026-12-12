import type { ButtonHTMLAttributes } from 'react';

export type ButtonVariant = 'primary' | 'secondary' | 'danger' | 'ghost';

interface Props extends ButtonHTMLAttributes<HTMLButtonElement> {
  variant?: ButtonVariant;
}

/** The one button of the design system. Defaults to {@code type="button"} so it never submits by accident. */
export function Button({ variant = 'secondary', type = 'button', className, ...rest }: Props) {
  const classes = ['do-button', `do-button--${variant}`, className].filter(Boolean).join(' ');
  return <button type={type} className={classes} {...rest} />;
}
