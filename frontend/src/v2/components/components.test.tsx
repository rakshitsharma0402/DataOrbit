import { act, fireEvent, render, screen } from '@testing-library/react';
import { useState } from 'react';
import { describe, expect, it, vi } from 'vitest';

import { expectNoAxeViolations } from '../test/axe.ts';
import { Button } from './Button.tsx';
import { DataTable } from './DataTable.tsx';
import { ConfirmDialog, Dialog } from './Dialog.tsx';
import { EmptyState, ErrorMessage, LiveIndicator, Skeleton, StatusBadge, ToastProvider } from './feedback.tsx';
import { Checkbox, SelectField, TextField } from './fields.tsx';
import { Tabs } from './Tabs.tsx';
import { useToast } from './toast.ts';
import { ApiError } from '../api/client.ts';

describe('Button', () => {
  it('is a real button that does not submit by default and is reachable by keyboard', async () => {
    const onClick = vi.fn();
    const { container } = render(<Button variant="primary" onClick={onClick}>Save</Button>);
    const button = screen.getByRole('button', { name: 'Save' });

    button.focus();
    fireEvent.click(button);

    expect(button).toHaveFocus();
    expect(button).toHaveAttribute('type', 'button');
    expect(onClick).toHaveBeenCalledOnce();
    await expectNoAxeViolations(container);
  });
});

describe('fields', () => {
  it('label their inputs and announce errors with them', async () => {
    const { container } = render(
      <form>
        <TextField label="Username" error="This field is required." hint="Letters and digits" />
        <SelectField label="Role" options={[{ value: 'MEMBER', label: 'Member' }]} />
        <Checkbox label="Platform administrator" />
      </form>,
    );
    const input = screen.getByLabelText('Username');

    expect(input).toHaveAttribute('aria-invalid', 'true');
    expect(input).toHaveAccessibleDescription('Letters and digits This field is required.');
    expect(screen.getByLabelText('Role')).toBeInstanceOf(HTMLSelectElement);
    expect(screen.getByLabelText('Platform administrator')).toHaveAttribute('type', 'checkbox');
    await expectNoAxeViolations(container);
  });
});

function DialogHarness({ onClose = () => undefined }: { onClose?: () => void }) {
  const [open, setOpen] = useState(false);
  return (
    <>
      <Button onClick={() => { setOpen(true); }}>Open</Button>
      <Dialog
        open={open}
        title="Add member"
        onClose={() => { setOpen(false); onClose(); }}
        footer={<><Button onClick={() => { setOpen(false); }}>Cancel</Button><Button variant="primary">Add</Button></>}
      >
        <TextField label="Account ID" />
      </Dialog>
    </>
  );
}

describe('Dialog', () => {
  it('moves focus in, keeps Tab inside, closes on Escape and returns focus to its opener', async () => {
    const onClose = vi.fn();
    const { baseElement } = render(<DialogHarness onClose={onClose} />);
    const opener = screen.getByRole('button', { name: 'Open' });
    opener.focus();
    fireEvent.click(opener);

    const dialog = screen.getByRole('dialog', { name: 'Add member' });
    expect(dialog).toHaveAttribute('aria-modal', 'true');
    expect(screen.getByLabelText('Account ID')).toHaveFocus();
    await expectNoAxeViolations(baseElement);

    const add = screen.getByRole('button', { name: 'Add' });
    add.focus();
    fireEvent.keyDown(add, { key: 'Tab' });
    expect(screen.getByLabelText('Account ID')).toHaveFocus();
    fireEvent.keyDown(screen.getByLabelText('Account ID'), { key: 'Tab', shiftKey: true });
    expect(add).toHaveFocus();

    fireEvent.keyDown(add, { key: 'Escape' });
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(onClose).toHaveBeenCalledOnce();
    expect(opener).toHaveFocus();
  });

  it('confirmations name the object and the consequence', async () => {
    const onConfirm = vi.fn();
    const { baseElement } = render(
      <ConfirmDialog open danger title="Remove Ada" message="Remove Ada from Default? Ada loses access at once."
        confirmLabel="Remove Ada" onConfirm={onConfirm} onCancel={() => undefined} />,
    );

    expect(screen.getByRole('dialog', { name: 'Remove Ada' })).toHaveTextContent('Ada loses access at once.');
    fireEvent.click(screen.getByRole('button', { name: 'Remove Ada' }));
    expect(onConfirm).toHaveBeenCalledOnce();
    await expectNoAxeViolations(baseElement);
  });
});

describe('Tabs', () => {
  it('has one tab stop and moves with the arrow keys, Home and End', async () => {
    const { container } = render(
      <Tabs label="Administration" tabs={[
        { id: 'a', label: 'Accounts', content: <p>Accounts panel</p> },
        { id: 'w', label: 'Workspaces', content: <p>Workspaces panel</p> },
        { id: 'x', label: 'Extra', content: <p>Extra panel</p> },
      ]} />,
    );
    const [accounts, workspaces, extra] = screen.getAllByRole('tab');

    expect(accounts).toHaveAttribute('tabindex', '0');
    expect(workspaces).toHaveAttribute('tabindex', '-1');
    fireEvent.keyDown(accounts as HTMLElement, { key: 'ArrowRight' });
    expect(workspaces).toHaveFocus();
    expect(workspaces).toHaveAttribute('aria-selected', 'true');
    expect(screen.getByRole('tabpanel')).toHaveTextContent('Workspaces panel');
    fireEvent.keyDown(workspaces as HTMLElement, { key: 'End' });
    expect(extra).toHaveFocus();
    fireEvent.keyDown(extra as HTMLElement, { key: 'ArrowRight' });
    expect(accounts).toHaveFocus();
    await expectNoAxeViolations(container);
  });
});

describe('DataTable', () => {
  const rows = [{ id: '1', name: 'Ada', size: 10 }, { id: '2', name: 'Grace', size: 2000 }];

  it('has a caption, sortable headers operable as buttons and a pager', async () => {
    const onSort = vi.fn();
    const onPage = vi.fn();
    const { container } = render(
      <DataTable caption="Members" rows={rows} rowKey={(r) => r.id} empty={<EmptyState title="None" />}
        sort={{ key: 'name', direction: 'ascending' }} onSort={onSort}
        page={{ number: 0, totalPages: 3 }} onPage={onPage}
        columns={[
          { key: 'name', header: 'Name', render: (r) => r.name, sortable: true },
          { key: 'size', header: 'Size', render: (r) => r.size, numeric: true, sortable: true },
        ]} />,
    );

    expect(screen.getByRole('table', { name: 'Members' })).toBeInTheDocument();
    expect(screen.getByRole('columnheader', { name: /Name/ })).toHaveAttribute('aria-sort', 'ascending');
    fireEvent.click(screen.getByRole('button', { name: 'Sort by Name' }));
    expect(onSort).toHaveBeenCalledWith({ key: 'name', direction: 'descending' });
    expect(screen.getByRole('button', { name: 'Previous page' })).toBeDisabled();
    fireEvent.click(screen.getByRole('button', { name: 'Next page' }));
    expect(onPage).toHaveBeenCalledWith(1);
    expect(screen.getByText('Page 1 of 3')).toBeInTheDocument();
    await expectNoAxeViolations(container);
  });

  it('shows the empty state instead of an empty table', () => {
    render(<DataTable caption="Members" rows={[]} rowKey={() => ''} columns={[]} empty={<EmptyState title="No members." />} />);
    expect(screen.queryByRole('table')).toBeNull();
    expect(screen.getByText('No members.')).toBeInTheDocument();
  });
});

describe('feedback', () => {
  it('badges carry text, not only colour', async () => {
    const { container } = render(<StatusBadge tone="danger" label="Disabled" />);
    expect(container).toHaveTextContent('Disabled');
    expect(container.querySelector('[aria-hidden="true"]')).toHaveTextContent('✕');
    await expectNoAxeViolations(container);
  });

  it('errors are alerts with a plain message and the reference, never internals', async () => {
    const error = new ApiError(409, { type: 'x', title: 'x', status: 409, code: 'LAST_ADMINISTRATOR', correlationId: 'abc-123', detail: 'internal detail' });
    const { container } = render(<ErrorMessage error={error} />);
    expect(screen.getByRole('alert')).toHaveTextContent('A workspace needs at least one administrator.');
    expect(screen.getByRole('alert')).toHaveTextContent('Reference: abc-123');
    expect(screen.getByRole('alert')).not.toHaveTextContent('internal detail');
    await expectNoAxeViolations(container);
  });

  it('the live indicator says in words whether updates are paused', async () => {
    const { container, rerender } = render(<LiveIndicator status="paused" />);
    expect(screen.getByRole('status')).toHaveTextContent('Live updates paused, reconnecting');
    rerender(<LiveIndicator status="live" />);
    expect(screen.getByRole('status')).toHaveTextContent('Live updates on');
    await expectNoAxeViolations(container);
  });

  it('skeletons are announced as loading', async () => {
    const { container } = render(<Skeleton lines={2} />);
    expect(container.firstChild).toHaveAttribute('aria-busy', 'true');
    expect(container).toHaveTextContent('Loading…');
    await expectNoAxeViolations(container);
  });

  it('toasts are announced politely and can be dismissed', async () => {
    vi.useFakeTimers();
    function Show() {
      const toast = useToast();
      return <Button onClick={() => { toast.show('Ada was added.'); }}>Show</Button>;
    }
    const { container } = render(<ToastProvider><Show /></ToastProvider>);
    fireEvent.click(screen.getByRole('button', { name: 'Show' }));
    expect(screen.getByRole('status')).toHaveTextContent('Ada was added.');
    fireEvent.click(screen.getByRole('button', { name: 'Dismiss notification' }));
    expect(screen.getByRole('status')).not.toHaveTextContent('Ada was added.');
    fireEvent.click(screen.getByRole('button', { name: 'Show' }));
    act(() => { vi.advanceTimersByTime(8000); });
    expect(screen.getByRole('status')).not.toHaveTextContent('Ada was added.');
    vi.useRealTimers();
    await expectNoAxeViolations(container);
  });
});
