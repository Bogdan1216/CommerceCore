import { act, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, expect, it, vi } from 'vitest';
import { ShoppingAssistant } from '../components/ShoppingAssistant';
import { askShoppingAssistant, type ShoppingReply } from '../api/shoppingAssistant';
import { ApiError } from '../api/client';

vi.mock('../api/shoppingAssistant', () => ({ askShoppingAssistant: vi.fn() }));
const ask = vi.mocked(askShoppingAssistant);
const reply: ShoppingReply = {
  status: 'RESULTS',
  reply: 'Current catalog matches.',
  clarification: null,
  comparison: null,
  products: [
    {
      id: 'product-1',
      categoryId: 'category-1',
      categoryName: 'Accessories',
      sku: 'MOUSE-1',
      name: 'Wireless mouse',
      slug: 'wireless-mouse',
      description: '<script>untrusted text</script>',
      price: '100.0000',
      currency: 'RON',
    },
  ],
  context: {
    language: 'en',
    filters: {
      terms: [['mouse']],
      exclusions: [],
      minPrice: null,
      maxPrice: '150',
      currency: 'RON',
    },
    productIds: ['product-1'],
    turns: 1,
  },
};

beforeEach(() => {
  ask.mockReset();
  ask.mockResolvedValue(reply);
});

it('submits with Enter while Shift+Enter preserves multiline input', async () => {
  mount();
  await open();
  await userEvent.type(screen.getByLabelText('Your shopping question'), 'Mouse');
  await userEvent.keyboard('{Shift>}{Enter}{/Shift}');
  expect(ask).not.toHaveBeenCalled();
  await userEvent.keyboard('{Enter}');
  await waitFor(() => expect(ask).toHaveBeenCalledTimes(1));
});

it('restores input focus after resetting an exhausted conversation', async () => {
  ask.mockResolvedValue({ ...reply, context: { ...reply.context, turns: 8 } });
  mount();
  await open();
  await send();
  await screen.findByText('Current catalog matches.');
  await userEvent.click(screen.getByRole('button', { name: 'Reset conversation' }));
  expect(screen.getByLabelText('Your shopping question')).toHaveFocus();
});

it('describes a three-product equal-price comparison without calling it a pair', async () => {
  ask.mockResolvedValue({
    ...reply,
    status: 'COMPARISON',
    products: [
      reply.products[0]!,
      { ...reply.products[0]!, id: 'product-2' },
      { ...reply.products[0]!, id: 'product-3' },
    ],
    comparison: { sameCurrency: true, cheaperProductId: null, samePrice: true },
  });
  mount();
  await open();
  await send();
  expect(await screen.findByText('These products have the same price.')).toBeInTheDocument();
});
function mount(signedIn = true) {
  return render(
    <MemoryRouter>
      <ShoppingAssistant signedIn={signedIn} />
    </MemoryRouter>,
  );
}
async function open() {
  await userEvent.click(screen.getByRole('button', { name: /shopping assistant/i }));
}
async function send(message = 'Mouse under 150 RON') {
  await userEvent.type(screen.getByLabelText('Your shopping question'), message);
  await userEvent.click(screen.getByRole('button', { name: 'Send' }));
}

it('opens, focuses the input, closes with Escape and restores entry focus', async () => {
  mount();
  await open();
  expect(screen.getByLabelText('Your shopping question')).toHaveFocus();
  await userEvent.keyboard('{Escape}');
  expect(screen.queryByRole('complementary')).not.toBeInTheDocument();
  expect(screen.getByRole('button', { name: /shopping assistant/i })).toHaveFocus();
});

it('requires sign-in without sending an anonymous provider request', async () => {
  mount(false);
  await open();
  expect(screen.getByRole('link', { name: /sign in to use/i })).toHaveAttribute('href', '/account');
  expect(screen.queryByRole('button', { name: 'Send' })).not.toBeInTheDocument();
  expect(ask).not.toHaveBeenCalled();
  expect(
    screen.getByText(/Messages and shopping preferences are sent to Google Gemini/),
  ).toBeInTheDocument();
});

it('renders grounded cards as safe text, navigates to real product details and sends bounded follow-up context', async () => {
  mount();
  await open();
  await send();
  expect(await screen.findByText('Current catalog matches.')).toBeInTheDocument();
  expect(screen.getByRole('link', { name: 'Wireless mouse' })).toHaveAttribute(
    'href',
    '/products/product-1',
  );
  expect(screen.getByText('<script>untrusted text</script>')).toBeInTheDocument();
  expect(screen.getByText('MOUSE-1 · RON 100.00')).toBeInTheDocument();
  await send('Show cheaper options');
  await waitFor(() => expect(ask).toHaveBeenCalledTimes(2));
  expect(ask.mock.calls[1]?.[1]).toEqual(reply.context);
  expect(localStorage.length).toBe(0);
  expect(sessionStorage.length).toBe(0);
});

it('prevents duplicate submissions and shows loading without retrying', async () => {
  ask.mockReturnValue(new Promise(() => {}));
  mount();
  await open();
  await send();
  expect(screen.getByRole('status')).toHaveTextContent(/checking the catalog/);
  await userEvent.click(screen.getByRole('button', { name: 'Send' }));
  expect(ask).toHaveBeenCalledTimes(1);
});

it('reset aborts in-flight requests and ignores their late responses', async () => {
  let complete!: (value: ShoppingReply) => void;
  ask.mockReturnValue(
    new Promise((resolve) => {
      complete = resolve;
    }),
  );
  mount();
  await open();
  await send();
  await userEvent.click(screen.getByRole('button', { name: 'Reset conversation' }));
  expect(ask.mock.calls[0]?.[2].aborted).toBe(true);
  await act(async () => complete(reply));
  expect(screen.queryByText('Current catalog matches.')).not.toBeInTheDocument();
  ask.mockResolvedValue(reply);
  await send('New search');
  await waitFor(() => expect(ask).toHaveBeenCalledTimes(2));
  expect(ask.mock.calls[1]?.[1]).toBeNull();
});

it('unmounting for logout or account switch aborts and removes prior context', async () => {
  const view = mount();
  await open();
  await send();
  await screen.findByText('Current catalog matches.');
  view.unmount();
  mount();
  await open();
  expect(screen.queryByText('Current catalog matches.')).not.toBeInTheDocument();
  await send('Another account');
  expect(ask.mock.calls.at(-1)?.[1]).toBeNull();
});

it('shows safe rate-limit errors without clearing the draft or automatically retrying', async () => {
  ask.mockRejectedValue(new ApiError(429));
  mount();
  await open();
  await send();
  expect(await screen.findByRole('alert')).toHaveTextContent('Too many requests');
  expect(screen.getByLabelText('Your shopping question')).toHaveValue('Mouse under 150 RON');
  expect(ask).toHaveBeenCalledTimes(1);
});

it('shows a factual comparison and bounds input and conversation length', async () => {
  ask.mockResolvedValue({
    ...reply,
    status: 'COMPARISON',
    comparison: { sameCurrency: true, cheaperProductId: 'product-1', samePrice: false },
    context: { ...reply.context, turns: 8 },
  });
  mount();
  await open();
  expect(screen.getByLabelText('Your shopping question')).toHaveAttribute('maxLength', '1000');
  await send();
  expect(
    await screen.findByText('Wireless mouse has the lower current price.'),
  ).toBeInTheDocument();
  expect(screen.getByLabelText('Your shopping question')).toBeDisabled();
});
