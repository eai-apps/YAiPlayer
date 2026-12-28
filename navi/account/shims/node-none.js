/* Node modules the desktop engine imports and the shell never calls. */
const none = () => {
    throw new Error('not available in the shell');
};
export const readFileSync = none;
export const readFile = none;
export const writeFile = none;
export const mkdir = none;
export const join = (...parts) => parts.join('/');
export const dirname = (path) => path;
export const connect = none;
export const request = none;
export default { request: none, connect: none };
