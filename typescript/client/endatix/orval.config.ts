import { defineConfig } from "orval";

export default defineConfig({
  endatix: {
    input: {
      target: "../../../specifications/endatix-api.yaml",
    },
    output: {
      target: "./src/generated/endatix.ts",
      schemas: "./src/generated/models",
      client: "react-query",
      mode: "split",
      override: {
        mutator: {
          path: "./src/axios-instance.ts",
          name: "customInstance",
        },
      },
    },
  },
});
