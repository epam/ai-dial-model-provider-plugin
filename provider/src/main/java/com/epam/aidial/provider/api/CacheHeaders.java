package com.epam.aidial.provider.api;

import io.vertx.core.MultiMap;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class CacheHeaders {

    private static final Logger log = LoggerFactory.getLogger(CacheHeaders.class);

    public static final String BREAKPOINT = "X-Dial-Cache-Breakpoint-Path";

    public static final String EXPIRE_AT = "X-Dial-Cache-Expire-At";

    private static final String PREFIX = "x-dial-cache-";

    private CacheHeaders() {}

    public static boolean asked(MultiMap requestHeaders) {
        return requestHeaders.contains(BREAKPOINT);
    }

    public static void stamp(MultiMap answerHeaders, CacheBreakpoint breakpoint, Instant now) {
        answerHeaders.set(BREAKPOINT, breakpoint.path().value());
        answerHeaders.set(EXPIRE_AT, Long.toString(now.getEpochSecond() + breakpoint.ttlSeconds()));
    }

    public static boolean isCacheHeader(String name) {
        return name.toLowerCase(Locale.ROOT).startsWith(PREFIX);
    }

    public static final class MessagesCacheHeaders {

        private final int tools;
        private final int systemBlocks;
        private final boolean hasInstructions;
        private final List<int[]> itemOfBlock;

        public MessagesCacheHeaders(int tools, int systemBlocks, boolean hasInstructions, List<int[]> itemOfBlock) {
            this.tools = tools;
            this.systemBlocks = systemBlocks;
            this.hasInstructions = hasInstructions;
            this.itemOfBlock = itemOfBlock;
        }

        public void toUpstream(MultiMap headers) {
            String value = headers.get(BREAKPOINT);
            headers.remove(BREAKPOINT);
            if (value == null) {
                return;
            }
            Optional<ResponsesCachePath> path = MessagesCachePath.parse(value).flatMap(this::toResponses);
            if (path.isPresent()) {
                headers.set(BREAKPOINT, path.get().value());
            } else {
                log.warn(
                        "Dropping the cache breakpoint: no element of the Responses request it is translated into: {}",
                        value);
            }
        }

        public void toClient(MultiMap upstreamHeaders, MultiMap clientHeaders) {
            String value = upstreamHeaders.get(BREAKPOINT);
            if (value == null) {
                return;
            }
            Optional<MessagesCachePath> path = ResponsesCachePath.parse(value).flatMap(this::toMessages);
            if (path.isEmpty()) {
                log.warn(
                        "Dropping the cache breakpoint: no block of the Messages request it is translated into: {}",
                        value);
                return;
            }
            clientHeaders.set(BREAKPOINT, path.get().value());
            String expireAt = upstreamHeaders.get(EXPIRE_AT);
            if (expireAt != null) {
                clientHeaders.set(EXPIRE_AT, expireAt);
            }
        }

        public Optional<ResponsesCachePath> toResponses(MessagesCachePath path) {
            return switch (path) {
                case MessagesCachePath.Tool tool ->
                    tool.index() < tools ? Optional.of(new ResponsesCachePath.Tool(tool.index())) : Optional.empty();
                case MessagesCachePath.SystemBlock system ->
                    system.index() < systemBlocks && hasInstructions
                            ? Optional.of(new ResponsesCachePath.Instructions())
                            : Optional.empty();
                case MessagesCachePath.MessageBlock block -> blockToResponses(block);
            };
        }

        private Optional<ResponsesCachePath> blockToResponses(MessagesCachePath.MessageBlock block) {
            if (block.message() >= itemOfBlock.size() || block.index() >= itemOfBlock.get(block.message()).length) {
                return Optional.empty();
            }
            int item = nearestKeptItem(block.message(), block.index());
            if (item >= 0) {
                return Optional.of(new ResponsesCachePath.InputItem(item));
            }
            if (hasInstructions) {
                return Optional.of(new ResponsesCachePath.Instructions());
            }
            return tools > 0 ? Optional.of(new ResponsesCachePath.Tool(tools - 1)) : Optional.empty();
        }

        private int nearestKeptItem(int message, int block) {
            for (int j = message; j >= 0; j--) {
                int[] blocks = itemOfBlock.get(j);
                for (int k = j == message ? block : blocks.length - 1; k >= 0; k--) {
                    if (blocks[k] >= 0) {
                        return blocks[k];
                    }
                }
            }
            return -1;
        }

        public Optional<MessagesCachePath> toMessages(ResponsesCachePath path) {
            return switch (path) {
                case ResponsesCachePath.Tool tool ->
                    tool.index() < tools ? Optional.of(new MessagesCachePath.Tool(tool.index())) : Optional.empty();
                case ResponsesCachePath.Instructions() ->
                    hasInstructions && systemBlocks > 0
                            ? Optional.of(new MessagesCachePath.SystemBlock(systemBlocks - 1))
                            : Optional.empty();
                case ResponsesCachePath.InputItem item -> itemToMessages(item);
            };
        }

        private Optional<MessagesCachePath> itemToMessages(ResponsesCachePath.InputItem item) {
            for (int j = itemOfBlock.size() - 1; j >= 0; j--) {
                int[] blocks = itemOfBlock.get(j);
                for (int k = blocks.length - 1; k >= 0; k--) {
                    if (blocks[k] == item.index()) {
                        return Optional.of(new MessagesCachePath.MessageBlock(j, k));
                    }
                }
            }
            return Optional.empty();
        }
    }

    /**
     * The cache affinity of a Responses client over a Messages upstream. The request's path is not sent upstream: the
     * Messages request asks for caching as a whole, and the upstream names where its cache ends, in the coordinates of
     * the Messages body, which this translates back to those of the Responses body the client sent.
     */
    public static final class ResponsesCacheHeaders {

        private final List<Integer> toolOfTool;
        private final List<Integer> inputOfSystemBlock;
        private final List<int[]> inputOfBlock;
        private final boolean asked;

        /**
         * @param toolOfTool for each tool of the Messages request, the index of the tool of the Responses request
         * @param inputOfSystemBlock for each block of {@code system}, the index of the input item it came from, or -1
         *     for the instructions
         * @param inputOfBlock for each message, for each block, the index of the input item it came from
         * @param asked whether the request carried the header: the client is told of a breakpoint only if it asked
         */
        public ResponsesCacheHeaders(
                List<Integer> toolOfTool, List<Integer> inputOfSystemBlock, List<int[]> inputOfBlock, boolean asked) {
            this.toolOfTool = toolOfTool;
            this.inputOfSystemBlock = inputOfSystemBlock;
            this.inputOfBlock = inputOfBlock;
            this.asked = asked;
        }

        public static boolean asked(MultiMap requestHeaders) {
            return CacheHeaders.asked(requestHeaders);
        }

        /** The request's own header says a position of the Responses body: not for the Messages upstream. */
        public void toUpstream(MultiMap headers) {
            headers.remove(BREAKPOINT);
        }

        public void toClient(MultiMap upstreamHeaders, MultiMap clientHeaders) {
            String value = upstreamHeaders.get(BREAKPOINT);
            if (value == null || !asked) {
                return;
            }
            Optional<ResponsesCachePath> path = MessagesCachePath.parse(value).flatMap(this::toResponses);
            if (path.isEmpty()) {
                log.warn(
                        "Dropping the cache breakpoint: no element of the Responses request it is translated from: {}",
                        value);
                return;
            }
            clientHeaders.set(BREAKPOINT, path.get().value());
            String expireAt = upstreamHeaders.get(EXPIRE_AT);
            if (expireAt != null) {
                clientHeaders.set(EXPIRE_AT, expireAt);
            }
        }

        public Optional<ResponsesCachePath> toResponses(MessagesCachePath path) {
            return switch (path) {
                case MessagesCachePath.Tool tool ->
                    tool.index() < toolOfTool.size()
                            ? Optional.of(new ResponsesCachePath.Tool(toolOfTool.get(tool.index())))
                            : Optional.empty();
                case MessagesCachePath.SystemBlock system ->
                    system.index() < inputOfSystemBlock.size()
                            ? Optional.of(source(inputOfSystemBlock.get(system.index())))
                            : Optional.empty();
                case MessagesCachePath.MessageBlock block -> blockToResponses(block);
            };
        }

        private static ResponsesCachePath source(int input) {
            return input < 0 ? new ResponsesCachePath.Instructions() : new ResponsesCachePath.InputItem(input);
        }

        private Optional<ResponsesCachePath> blockToResponses(MessagesCachePath.MessageBlock block) {
            if (block.message() >= inputOfBlock.size() || block.index() >= inputOfBlock.get(block.message()).length) {
                return Optional.empty();
            }
            for (int j = block.message(); j >= 0; j--) {
                int[] blocks = inputOfBlock.get(j);
                for (int k = j == block.message() ? block.index() : blocks.length - 1; k >= 0; k--) {
                    if (blocks[k] >= 0) {
                        return Optional.of(new ResponsesCachePath.InputItem(blocks[k]));
                    }
                }
            }
            return Optional.empty();
        }
    }
}
