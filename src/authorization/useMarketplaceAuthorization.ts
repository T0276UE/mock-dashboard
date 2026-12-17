import { useCallback } from 'react';
import { useUser } from '../context/UserContext';
import { can, type MarketplaceAction, type MarketplaceResource } from './policy';

export function useMarketplaceAuthorization() {
  const { currentUser } = useUser();

  return useCallback(
    (action: MarketplaceAction, resource: MarketplaceResource) => can(currentUser, action, resource),
    [currentUser],
  );
}
