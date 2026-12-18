declare module 'json-bigint' {
  interface JSONBigOptions {
    storeAsString?: boolean
    useNativeBigInt?: boolean
    alwaysParseAsBig?: boolean
    protoAction?: 'error' | 'ignore' | 'preserve'
    constructorAction?: 'error' | 'ignore' | 'preserve'
  }
  interface JSONBig {
    parse(text: string, reviver?: (key: string, value: any) => any): any
    stringify(value: any, replacer?: any, space?: any): string
  }
  export default function JSONBigFactory(options?: JSONBigOptions): JSONBig
}
