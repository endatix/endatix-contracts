using System.Text.Json;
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
        var schemaName = string.Concat(eventVersion.Split('.').Select(part => char.ToUpperInvariant(part[0]) + part[1..]));
        var document = await OpenApiYamlDocument.FromFileAsync(Path.Combine(_specifications, "events", $"{eventVersion}.yaml"));
        var schema = document.Components.Schemas[schemaName];
        using var example = JsonDocument.Parse(
            await File.ReadAllTextAsync(Path.Combine(_specifications, "events", $"{eventVersion}.example.json")));

        // Act
        var errors = schema.Validate(example.RootElement.GetProperty("data").GetRawText());

        // Assert
        Assert.Empty(errors);
        Assert.NotEmpty(schema.Validate("{}"));
        Assert.Equal(eventVersion[..eventVersion.LastIndexOf('.')], example.RootElement.GetProperty("type").GetString());
        Assert.EndsWith($"/{eventVersion}.json", example.RootElement.GetProperty("dataschema").GetString());
    }

    [Theory]
    [MemberData(nameof(EventVersions))]
    public async Task EntryDocument_ForEachEventVersion_ListsIt(string eventVersion)
    {
        // Act
        var entryDocument = await File.ReadAllTextAsync(Path.Combine(_specifications, "events-api.yaml"));

        // Assert
        Assert.Contains($"  /{eventVersion}:", entryDocument);
    }
}
