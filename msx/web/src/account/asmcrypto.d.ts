declare module "asmcrypto.js" {
  export function Pbkdf2HmacSha256(password: Uint8Array, salt: Uint8Array, count: number, length: number): Uint8Array;
  export class AES_GCM {
    static encrypt(cleartext: Uint8Array, key: Uint8Array, nonce: Uint8Array): Uint8Array;
    static decrypt(ciphertext: Uint8Array, key: Uint8Array, nonce: Uint8Array): Uint8Array;
  }
  export class Sha256 {
    process(data: Uint8Array): Sha256;
    finish(): { result: Uint8Array | null };
  }
  export class HmacSha256 {
    constructor(key: Uint8Array);
    process(data: Uint8Array): HmacSha256;
    finish(): { result: Uint8Array | null };
  }
}
