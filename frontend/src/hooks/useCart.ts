import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useAuth } from '../auth/AuthProvider';
import { cartApi } from '../api/operations';

type CartOperation =
  | { action: 'add' | 'set'; productId: string; quantity: number }
  | { action: 'remove'; productId: string };

export function cartStorageKey(userId: string) {
  return `commercecore.cart.${userId}`;
}

export function useCart() {
  const { user } = useAuth();
  const cache = useQueryClient();
  const key = ['cart', user?.id];
  const storedId = user ? sessionStorage.getItem(cartStorageKey(user.id)) : null;
  const cart = useQuery({
    queryKey: key,
    queryFn: () => (storedId ? cartApi.get(storedId) : Promise.resolve(null)),
    enabled: !!user,
    retry: false,
  });
  const mutation = useMutation({
    mutationFn: async (operation: CartOperation) => {
      if (!user) throw new Error('Sign in before adding to your bag.');
      let id = sessionStorage.getItem(cartStorageKey(user.id));
      if (!id) {
        if (operation.action !== 'add')
          throw new Error('Your bag is unavailable. Reload before editing it.');
        const created = await cartApi.create();
        id = created.id;
        sessionStorage.setItem(cartStorageKey(user.id), id);
      }
      if (operation.action === 'remove') {
        await cartApi.remove(id, operation.productId);
        return cartApi.get(id);
      }
      return operation.action === 'add'
        ? cartApi.add(id, operation.productId, operation.quantity)
        : cartApi.set(id, operation.productId, operation.quantity);
    },
    onSuccess: (result) => cache.setQueryData(key, result),
  });
  return { ...cart, mutation };
}
