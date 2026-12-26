import type { ComponentProps } from 'react';
import { Button } from './ui/button';

export default function PlayerControl({ children, ...props }: ComponentProps<typeof Button>) {
  return <Button {...props}>{children}</Button>;
}
