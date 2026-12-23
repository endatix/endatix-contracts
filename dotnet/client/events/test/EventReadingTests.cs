using System.Text.Json;
using Endatix.Events.Contracts.Model;
using Endatix.Events.Contracts.Tests.Generated.Model;
using Xunit;

namespace Endatix.Events.Contracts.Tests;

public class EventReadingTests
{
    private static readonly JsonSerializerOptions _options = new()
    {
        Converters =
        {
            new SubmissionUpdatedV1JsonConverter(),
            new SubmissionUpdatedV1ChangeJsonConverter(),
            new OptionalFieldsJsonConverter(),
            new SourceJsonConverter()
        }
    };

    [Theory]
    [InlineData("""{"formId":"3","submissionId":"6","changes":["answers"]}""")]
    [InlineData("""{"formId":"3","submissionId":"6","changes":["answers"],"added":1}""")]
    public void Read_ValidBody_ReturnsItsValues(string json)
    {
        // Act
        var body = JsonSerializer.Deserialize<SubmissionUpdatedV1>(json, _options)!;

        // Assert
        Assert.Equal("3", body.FormId);
        Assert.Equal("6", body.SubmissionId);
        Assert.Equal([SubmissionUpdatedV1Change.Answers], body.Changes);
    }

    [Theory]
    [InlineData("""{"formId":"3","changes":["answers"]}""", typeof(ArgumentException))]
    [InlineData("""{"formId":"3","submissionId":"6","changes":["other"]}""", typeof(JsonException))]
    [InlineData("""{"formId":"3","submissionId":"6","changes":[99]}""", typeof(JsonException))]
    [InlineData("""{"formId":"3","submissionId":"6","changes":["answers,test"]}""", typeof(JsonException))]
    public void Read_InvalidBody_Throws(string json, Type expected)
    {
        // Act
        var read = () => JsonSerializer.Deserialize<SubmissionUpdatedV1>(json, _options);

        // Assert
        Assert.Throws(expected, read);
    }

    [Fact]
    public void Read_OptionalFields_ReturnsTheirValues()
    {
        // Act
        var body = JsonSerializer.Deserialize<OptionalFields>("""{"source":"hub"}""", _options)!;

        // Assert
        Assert.Equal(Source.Hub, body.Source);
        Assert.Null(body.Note);
    }

    [Theory]
    [InlineData("""{"note":null}""", typeof(ArgumentNullException))]
    [InlineData("""{"source":"hub,api"}""", typeof(ArgumentNullException))]
    [InlineData("""{"source":99}""", typeof(JsonException))]
    public void Read_InvalidOptionalField_Throws(string json, Type expected)
    {
        // Act
        var read = () => JsonSerializer.Deserialize<OptionalFields>(json, _options);

        // Assert
        Assert.Throws(expected, read);
    }
}
