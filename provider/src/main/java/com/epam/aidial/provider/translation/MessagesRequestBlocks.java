package com.epam.aidial.provider.translation;

import com.anthropic.models.beta.messages.BetaBase64ImageSource;
import com.anthropic.models.beta.messages.BetaBase64PdfSource;
import com.anthropic.models.beta.messages.BetaContentBlockParam;
import com.anthropic.models.beta.messages.BetaImageBlockParam;
import com.anthropic.models.beta.messages.BetaPlainTextSource;
import com.anthropic.models.beta.messages.BetaRequestDocumentBlock;
import com.anthropic.models.beta.messages.BetaTextBlockParam;
import com.anthropic.models.beta.messages.BetaToolResultBlockParam;
import com.anthropic.models.beta.messages.BetaUrlImageSource;
import com.anthropic.models.beta.messages.BetaUrlPdfSource;
import com.epam.aidial.provider.api.InvalidRequestException;
import com.openai.models.responses.ResponseFunctionCallOutputItem;
import com.openai.models.responses.ResponseInputContent;
import com.openai.models.responses.ResponseInputFile;
import com.openai.models.responses.ResponseInputFileContent;
import com.openai.models.responses.ResponseInputImage;
import com.openai.models.responses.ResponseInputImageContent;
import com.openai.models.responses.ResponseOutputMessage;
import com.openai.models.responses.ResponseOutputRefusal;
import com.openai.models.responses.ResponseOutputText;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

/**
 * The parts of a Responses API message, and of a function's output, as blocks of a Messages API message. A part the
 * Messages API has no block for is dropped, with a warning; one that cannot be translated at all (a file of the OpenAI
 * Files API, a media type Claude does not read) is a 400. The mirror of {@link ResponsesContentParts}.
 */
final class MessagesRequestBlocks {

    private static final String FILES_API_UNSUPPORTED = "Files uploaded via OpenAI Files API aren't supported.";
    private static final String PDF = "application/pdf";

    private final Dropped dropped;

    MessagesRequestBlocks(Dropped dropped) {
        this.dropped = dropped;
    }

    static BetaContentBlockParam text(String text) {
        return BetaContentBlockParam.ofText(
                BetaTextBlockParam.builder().text(text).build());
    }

    /** Empty for a text with nothing in it: the Messages API refuses a blank text block. */
    static List<BetaContentBlockParam> texts(String text) {
        return text.isBlank() ? List.of() : List.of(text(text));
    }

    List<BetaContentBlockParam> of(ResponseInputContent part) {
        if (part.isInputText()) {
            return texts(part.asInputText().text());
        }
        if (part.isInputImage()) {
            return List.of(image(part.asInputImage()));
        }
        if (part.isInputFile()) {
            return file(part.asInputFile());
        }
        return outputText(part).map(MessagesRequestBlocks::texts).orElseGet(() -> {
            dropped.add(
                    "input content part " + ResponsesJson.getType(part._json().orElse(null)));
            return List.of();
        });
    }

    /** An {@code output_text} or {@code refusal} part of an assistant message the client sends back. */
    private static Optional<String> outputText(ResponseInputContent part) {
        var output = ResponsesJson.convert(part, ResponseOutputMessage.Content.class);
        return output.outputText().map(ResponseOutputText::text).or(() -> output.refusal()
                .map(ResponseOutputRefusal::refusal));
    }

    private BetaContentBlockParam image(ResponseInputImage image) {
        if (image.fileId().isPresent()) {
            throw new InvalidRequestException(FILES_API_UNSUPPORTED);
        }
        String url = image.imageUrl().orElseThrow(() -> new InvalidRequestException("input_image: no image_url"));
        return BetaContentBlockParam.ofImage(
                BetaImageBlockParam.builder().source(imageSource(url)).build());
    }

    private static BetaImageBlockParam.Source imageSource(String url) {
        Optional<DataUrl> data = DataUrl.parse(url);
        if (data.isEmpty()) {
            return BetaImageBlockParam.Source.ofUrl(
                    BetaUrlImageSource.builder().url(url).build());
        }
        String name =
                data.get().mediaType().isEmpty() ? "image/png" : data.get().mediaType();
        var mediaType = BetaBase64ImageSource.MediaType.of(name);
        if (!mediaType.isValid()) {
            throw new InvalidRequestException("input_image: media type " + name + " is not supported");
        }
        return BetaImageBlockParam.Source.ofBase64(BetaBase64ImageSource.builder()
                .data(data.get().data())
                .mediaType(mediaType)
                .build());
    }

    private List<BetaContentBlockParam> file(ResponseInputFile file) {
        if (file.fileId().isPresent()) {
            throw new InvalidRequestException(FILES_API_UNSUPPORTED);
        }
        if (file.fileUrl().isPresent()) {
            return List.of(document(
                    BetaRequestDocumentBlock.Source.ofUrl(
                            BetaUrlPdfSource.builder().url(file.fileUrl().get()).build()),
                    file.filename()));
        }
        Optional<DataUrl> data = file.fileData().flatMap(DataUrl::parse);
        if (data.isEmpty()) {
            // raw base64: the Responses API takes it as the file's bytes, which Claude reads as a PDF
            return file.fileData()
                    .map(base64 -> List.of(base64Document(PDF, base64, file.filename())))
                    .orElseGet(() -> {
                        dropped.add("input_file without file_data, file_url or file_id");
                        return List.of();
                    });
        }
        String mediaType = data.get().mediaType();
        if (mediaType.startsWith("text/")
                || mediaType.equals("application/json")
                || mediaType.endsWith("+json")
                || mediaType.endsWith("+xml")) {
            String text = new String(decodeBase64(data.get().data()), StandardCharsets.UTF_8);
            return List.of(document(
                    BetaRequestDocumentBlock.Source.ofText(
                            BetaPlainTextSource.builder().data(text).build()),
                    file.filename()));
        }
        // Which types the API reads is its to say
        return List.of(
                base64Document(mediaType.isEmpty() ? PDF : mediaType, data.get().data(), file.filename()));
    }

    private static byte[] decodeBase64(String base64) {
        try {
            return Base64.getDecoder().decode(base64);
        } catch (IllegalArgumentException e) {
            throw new InvalidRequestException("input_file: file_data is not valid base64");
        }
    }

    private static BetaContentBlockParam base64Document(String mediaType, String base64, Optional<String> filename) {
        return document(
                BetaRequestDocumentBlock.Source.ofBase64(BetaBase64PdfSource.builder()
                        .data(base64)
                        .mediaType(com.anthropic.core.JsonValue.from(mediaType))
                        .build()),
                filename);
    }

    private static BetaContentBlockParam document(BetaRequestDocumentBlock.Source source, Optional<String> filename) {
        var document = BetaRequestDocumentBlock.builder().source(source);
        filename.filter(name -> !name.isEmpty()).ifPresent(document::title);
        return BetaContentBlockParam.ofDocument(document.build());
    }

    /** The content of a {@code tool_result}: its text, or its blocks when there is more than text. */
    BetaToolResultBlockParam.Content toolOutput(List<ResponseFunctionCallOutputItem> items) {
        var blocks = new ArrayList<BetaToolResultBlockParam.Content.Block>();
        for (var item : items) {
            if (item.isInputText()) {
                String text = item.asInputText().text();
                if (!text.isBlank()) {
                    blocks.add(BetaToolResultBlockParam.Content.Block.ofText(text));
                }
            } else if (item.isInputImage()) {
                blocks.add(BetaToolResultBlockParam.Content.Block.ofImage(toolImage(item.asInputImage())));
            } else if (item.isInputFile()) {
                for (var block : toolFile(item.asInputFile())) {
                    blocks.add(BetaToolResultBlockParam.Content.Block.ofDocument(block.asDocument()));
                }
            } else {
                dropped.add("function_call_output part "
                        + ResponsesJson.getType(item._json().orElse(null)));
            }
        }
        return BetaToolResultBlockParam.Content.ofBlocks(blocks);
    }

    private BetaImageBlockParam toolImage(ResponseInputImageContent image) {
        if (image.fileId().isPresent()) {
            throw new InvalidRequestException(FILES_API_UNSUPPORTED);
        }
        String url = image.imageUrl().orElseThrow(() -> new InvalidRequestException("input_image: no image_url"));
        return BetaImageBlockParam.builder().source(imageSource(url)).build();
    }

    private List<BetaContentBlockParam> toolFile(ResponseInputFileContent file) {
        var input = ResponseInputFile.builder();
        file.filename().ifPresent(input::filename);
        file.fileData().ifPresent(input::fileData);
        file.fileUrl().ifPresent(input::fileUrl);
        file.fileId().ifPresent(input::fileId);
        return file(input.build());
    }
}
