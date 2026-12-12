import { describe, expect, it } from 'vitest';

import openApi from '../../../../docs/api/openapi-v2.json?raw';
import { mirroredSchemas } from './types.ts';

interface Document {
  components: { schemas: Record<string, { properties?: Record<string, unknown> }> };
}

const document = JSON.parse(openApi) as Document;

describe('the frontend API types', () => {
  it.each(Object.entries(mirroredSchemas))('mirror the fields of the %s schema', (name, fields) => {
    const schema = document.components.schemas[name];
    expect(schema, `schema ${name} exists`).toBeDefined();
    expect(Object.keys(schema?.properties ?? {}).sort()).toEqual([...fields].sort());
  });
});
