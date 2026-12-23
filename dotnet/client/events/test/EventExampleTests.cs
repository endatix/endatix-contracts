using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;
using NJsonSchema;
using NSwag;
using Xunit;

namespace Endatix.Events.Contracts.Tests;

public class EventExampleTests
{
    private static readonly string _specifications = Path.Combine(AppContext.BaseDirectory, "specifications");

    public static TheoryData<string> EventVersions => new(
        Directory.GetFiles(Path.Combine(_specifications, "events"), "*.yaml").Select(f => Path.GetFileNameWithoutExtension(f)));

    [Theory]
    [MemberData(nameof(EventVersions))]
    public async Task Example_OfEachEventVersion_MatchesItsSchema(string eventVersion)
    {
        // Arrange
        var document = await OpenApiYamlDocument.FromFileAsync(Path.Combine(_specifications, "events", $"{eventVersion}.yaml"));
        var schema = document.Components.Schemas[SchemaName(eventVersion)];
        var example = await ReadExampleAsync(eventVersion);

        // Act
        var errors = schema.Validate(example["data"]!.ToJsonString());

        // Assert
        Assert.Empty(errors);
        Assert.NotEmpty(schema.Validate("{}"));
    }

    [Theory]
    [MemberData(nameof(EventVersions))]
    public async Task Schemas_OfEachEventVersion_AreAllUsedByItsBody(string eventVersion)
    {
        // Arrange
        var document = await OpenApiYamlDocument.FromFileAsync(Path.Combine(_specifications, "events", $"{eventVersion}.yaml"));
        var used = new HashSet<JsonSchema>();

        // Act
        AddWithReferenced(document.Components.Schemas[SchemaName(eventVersion)], used);

        // Assert: the compatibility check does not see an unused schema.
        Assert.Empty(document.Components.Schemas.Where(schema => !used.Contains(schema.Value.ActualSchema)).Select(schema => schema.Key));
    }

    [Theory]
    [MemberData(nameof(EventVersions))]
    public async Task Example_OfEachEventVersion_MatchesTheEnvelope(string eventVersion)
    {
        // Arrange
        // The schema library reads the components of OpenAPI documents only.
        var asyncApi = await File.ReadAllTextAsync(Path.Combine(_specifications, "events-asyncapi.yaml"));
        var document = await OpenApiYamlDocument.FromYamlAsync(asyncApi.Replace("asyncapi: 3.0.0", "openapi: 3.0.3"));
        var envelope = document.Components.Schemas["CloudEvent"];
        var example = await ReadExampleAsync(eventVersion);

        // Act
        var errors = envelope.Validate(example.ToJsonString());

        // Assert
        Assert.Empty(errors);
        Assert.NotEmpty(envelope.Validate("{}"));
        Assert.Equal(EventType(eventVersion), (string?)example["type"]);
        Assert.EndsWith($"/{eventVersion}.yaml", (string?)example["dataschema"]);
    }

    [Theory]
    [MemberData(nameof(EventVersions))]
    public async Task Example_ReadAndWrittenBack_StaysTheSame(string eventVersion)
    {
        // Arrange
        var bodyType = typeof(EventJson).Assembly.GetType($"Endatix.Events.Contracts.Model.{SchemaName(eventVersion)}", throwOnError: true)!;
        var data = (await ReadExampleAsync(eventVersion))["data"]!;

        // Act
        var body = JsonSerializer.Deserialize(data.ToJsonString(), bodyType, EventJson.Options);
        var written = JsonSerializer.Serialize(body, bodyType, EventJson.Options);

        // Assert
        Assert.True(JsonNode.DeepEquals(data, JsonNode.Parse(written)), written);
    }

    [Theory]
    [MemberData(nameof(EventVersions))]
    public async Task EntryDocuments_ForEachEventVersion_ListIt(string eventVersion)
    {
        // Act
        var openApi = await File.ReadAllTextAsync(Path.Combine(_specifications, "events-api.yaml"));
        var asyncApi = await File.ReadAllTextAsync(Path.Combine(_specifications, "events-asyncapi.yaml"));

        // Assert
        var schemaReference = $"$ref: './events/{eventVersion}.yaml#/components/schemas/{SchemaName(eventVersion)}'";
        Assert.Contains($"  /{eventVersion}:", openApi);
        Assert.Equal(2, openApi.Split(schemaReference).Length - 1);
        Assert.Contains($"  {eventVersion}:", asyncApi);
        Assert.Contains($"type: {{ const: {EventType(eventVersion)} }}", asyncApi);
        Assert.Contains(schemaReference, asyncApi);
    }

    [Fact]
    public void Assembly_HoldsNoBuildPath()
    {
        // Arrange
        var output = AppContext.BaseDirectory;
        var repositoryRoot = output[..output.LastIndexOf(Path.Combine("dotnet", "client", "events"), StringComparison.Ordinal)];

        // Act
        var assembly = Encoding.Latin1.GetString(File.ReadAllBytes(typeof(EventJson).Assembly.Location));

        // Assert
        Assert.DoesNotContain(repositoryRoot, assembly);
    }

    private static void AddWithReferenced(JsonSchema? schema, HashSet<JsonSchema> used)
    {
        if (schema is null || !used.Add(schema.ActualSchema))
        {
            return;
        }

        var actual = schema.ActualSchema;
        JsonSchema?[] children =
            [.. actual.Properties.Values, .. actual.AllOf, .. actual.AnyOf, .. actual.OneOf, actual.Not, actual.Item, actual.AdditionalPropertiesSchema];
        foreach (var child in children)
        {
            AddWithReferenced(child, used);
        }
    }

    private static string EventType(string eventVersion) => eventVersion[..eventVersion.LastIndexOf('.')];

    private static string SchemaName(string eventVersion) =>
        string.Concat(eventVersion.Split('.').Select(part => char.ToUpperInvariant(part[0]) + part[1..]));

    private static async Task<JsonNode> ReadExampleAsync(string eventVersion) =>
        JsonNode.Parse(await File.ReadAllTextAsync(Path.Combine(_specifications, "events", $"{eventVersion}.example.json")))!;
}
