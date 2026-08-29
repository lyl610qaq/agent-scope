package com.example.demoscope.biz.tool;

import com.example.demoscope.common.tool.ToolCallStatus;
import com.example.demoscope.domain.evidence.EvidenceSourceType;
import com.example.demoscope.domain.evidence.RawEvidence;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class ToolEvidenceBatchMapper {

    private static final Logger log = LoggerFactory.getLogger(
            ToolEvidenceBatchMapper.class);

    private final ObjectMapper objectMapper;

    public ToolEvidenceBatchMapper(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(
                objectMapper,
                "objectMapper");
    }

    public List<RawEvidence> map(List<ExecutedToolCall> calls) {
        List<ExecutedToolCall> copied = List.copyOf(
                Objects.requireNonNull(calls, "calls"));
        List<RawEvidence> evidence = new ArrayList<>();
        for (ExecutedToolCall executed : copied) {
            if (executed.result().status() != ToolCallStatus.SUCCESS) {
                continue;
            }
            try {
                evidence.addAll(mapSuccessful(executed));
            } catch (RuntimeException exception) {
                warn(executed, null, "invalid_payload");
            }
        }
        return List.copyOf(evidence);
    }

    private List<RawEvidence> mapSuccessful(ExecutedToolCall executed) {
        return switch (executed.call().functionName()) {
            case "query_rag_knowledge" -> mapRag(executed);
            case "search_component_evidence" -> mapTavily(executed);
            case "query_database" -> mapDatabase(executed);
            default -> List.of();
        };
    }

    private List<RawEvidence> mapRag(ExecutedToolCall executed) {
        List<?> chunks = listField(executed, "chunks");
        if (chunks == null) {
            return List.of();
        }
        List<RawEvidence> evidence = new ArrayList<>();
        for (int index = 0; index < chunks.size(); index++) {
            Map<?, ?> chunk = mapItem(executed, chunks.get(index), index);
            if (chunk == null) {
                continue;
            }
            String source = text(chunk.get("source"));
            String content = text(chunk.get("content"));
            if (source == null || content == null) {
                warn(executed, index, "invalid_rag_item");
                continue;
            }
            evidence.add(new RawEvidence(
                    EvidenceSourceType.RAG,
                    source,
                    source,
                    content,
                    baseMetadata(executed),
                    index + 1,
                    null));
        }
        return evidence;
    }

    private List<RawEvidence> mapTavily(ExecutedToolCall executed) {
        List<?> items = listField(executed, "evidence");
        if (items == null) {
            return List.of();
        }
        List<RawEvidence> evidence = new ArrayList<>();
        for (int index = 0; index < items.size(); index++) {
            Map<?, ?> item = mapItem(executed, items.get(index), index);
            if (item == null) {
                continue;
            }
            String authorityType = authorityType(item.get("type"));
            String title = text(item.get("title"));
            String url = text(item.get("url"));
            String content = text(item.get("content"));
            if (authorityType == null
                    || title == null
                    || url == null
                    || content == null) {
                warn(executed, index, "invalid_tavily_item");
                continue;
            }
            Map<String, Object> metadata = baseMetadata(executed);
            metadata.put("authorityType", authorityType);
            evidence.add(new RawEvidence(
                    EvidenceSourceType.TAVILY,
                    url,
                    title,
                    content,
                    metadata,
                    index + 1,
                    score(item.get("score"))));
        }
        return evidence;
    }

    private List<RawEvidence> mapDatabase(ExecutedToolCall executed) {
        String queryCode = text(executed.result().payload().get("queryCode"));
        List<String> fields = stringList(
                executed.result().payload().get("fields"));
        List<?> rows = listField(executed, "rows");
        if (queryCode == null || fields == null || rows == null) {
            warn(executed, null, "invalid_database_payload");
            return List.of();
        }

        List<RawEvidence> evidence = new ArrayList<>();
        for (int index = 0; index < rows.size(); index++) {
            Map<?, ?> row = mapItem(executed, rows.get(index), index);
            if (row == null) {
                continue;
            }
            Map<String, Object> selected = selectedFields(row, fields);
            String content;
            try {
                content = objectMapper.writeValueAsString(selected);
            } catch (JsonProcessingException exception) {
                warn(executed, index, "invalid_database_row");
                continue;
            }
            Map<String, Object> metadata = baseMetadata(executed);
            metadata.put("queryCode", queryCode);
            metadata.put("fields", fields);
            metadata.put("rowNumber", index + 1);
            evidence.add(new RawEvidence(
                    EvidenceSourceType.DATABASE,
                    queryCode + "#" + (index + 1),
                    queryCode,
                    content,
                    metadata,
                    index + 1,
                    null));
        }
        return evidence;
    }

    private List<?> listField(ExecutedToolCall executed, String name) {
        Object value = executed.result().payload().get(name);
        if (value instanceof List<?> list) {
            return list;
        }
        warn(executed, null, "invalid_" + name + "_field");
        return null;
    }

    private Map<?, ?> mapItem(
            ExecutedToolCall executed,
            Object value,
            int index) {
        if (value instanceof Map<?, ?> map) {
            return map;
        }
        warn(executed, index, "item_not_object");
        return null;
    }

    private Map<String, Object> selectedFields(
            Map<?, ?> row,
            List<String> fields) {
        Map<String, Object> selected = new LinkedHashMap<>();
        for (String field : fields) {
            selected.put(field, row.get(field));
        }
        return selected;
    }

    private List<String> stringList(Object value) {
        if (!(value instanceof List<?> list)) {
            return null;
        }
        List<String> strings = new ArrayList<>(list.size());
        for (Object item : list) {
            String text = text(item);
            if (text == null) {
                return null;
            }
            strings.add(text);
        }
        return strings.isEmpty() ? null : List.copyOf(strings);
    }

    private Map<String, Object> baseMetadata(ExecutedToolCall executed) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("originToolCallId", executed.call().id());
        metadata.put("toolName", executed.call().functionName());
        return metadata;
    }

    private String authorityType(Object value) {
        String type = text(value);
        if ("OFFICIAL_DOC".equals(type)
                || "STACK_OVERFLOW".equals(type)) {
            return type;
        }
        return null;
    }

    private String text(Object value) {
        if (!(value instanceof String text)) {
            return null;
        }
        String stripped = text.strip();
        return stripped.isEmpty() ? null : stripped;
    }

    private Double score(Object value) {
        if (!(value instanceof Number number)) {
            return null;
        }
        double score = number.doubleValue();
        return Double.isFinite(score) && score >= 0.0 && score <= 1.0
                ? score
                : null;
    }

    private void warn(
            ExecutedToolCall executed,
            Integer itemIndex,
            String reason) {
        log.warn(
                "event=TOOL_EVIDENCE_MAPPING_SKIPPED toolCallId={} toolName={} itemIndex={} reason={}",
                executed.call().id(),
                executed.call().functionName(),
                itemIndex,
                reason);
    }
}
