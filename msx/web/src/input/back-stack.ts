export interface RouteState {
  name: string;
  params?: { [k: string]: string };
}

export class BackStack {
  stack: RouteState[] = [];

  push(route: RouteState): void {
    this.stack.push(route);
  }

  replace(route: RouteState): void {
    if (this.stack.length) this.stack[this.stack.length - 1] = route;
    else this.stack.push(route);
  }

  pop(): RouteState | null {
    if (this.stack.length <= 1) return null;
    this.stack.pop();
    return this.current();
  }

  current(): RouteState | null {
    if (!this.stack.length) return null;
    return this.stack[this.stack.length - 1];
  }

  reset(route: RouteState): void {
    this.stack = [route];
  }

  depth(): number {
    return this.stack.length;
  }
}
