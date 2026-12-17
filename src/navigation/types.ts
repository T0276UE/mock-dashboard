export type Role = 'user' | 'admin';

export interface NavRoute {
  id: string;
  path: string;
  name: string;
  component?: string;
  exact?: boolean;
  requiredPermissions?: string[];
  icon?: string;
  hideFromNavigation?: boolean;
}
