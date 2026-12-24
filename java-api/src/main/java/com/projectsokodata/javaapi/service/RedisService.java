package com.projectsokodata.javaapi.service;

import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.Limit;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.connection.stream.*;
import org.springframework.stereotype.Service;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.time.Duration;
import java.util.*;

@Service
@RequiredArgsConstructor
@Slf4j
public class RedisService {
    private final RedisTemplate<String, Object> redisTemplate;

    /** Reads the latest N entries from the stream, oldest first */
    public List<MapRecord<String, Object, Object>> readLatest(String streamKey, int count) {
        try {
            log.debug("Reading latest {} entries from stream: {}", count, streamKey);
            
            if (count <= 0) {
                return Collections.emptyList();
            }

            // Read backwards from the end. Reading forwards from "0" with a COUNT
            // returns the oldest N entries, not the latest.
            List<MapRecord<String, Object, Object>> newestFirst = redisTemplate.<Object, Object>opsForStream()
                    .reverseRange(streamKey, Range.unbounded(), Limit.limit().count(count));
            if (newestFirst == null) {
                return Collections.emptyList();
            }

            List<MapRecord<String, Object, Object>> records = new ArrayList<>(newestFirst);
            Collections.reverse(records);
            log.debug("Read {} records from the end of stream {}", records.size(), streamKey);
            return records;
        } catch (Exception e) {
            log.error("Error reading latest from stream {}: {}", streamKey, e.getMessage());
            return Collections.emptyList();
        }
    }

    /** Reads from a specific ID range */
    public List<MapRecord<String, Object, Object>> readRange(String streamKey, String fromId, int count) {
        try {
            log.debug("Reading {} entries from stream {} starting from ID: {}", count, streamKey, fromId);
            
            StreamReadOptions options = StreamReadOptions.empty().count(count);
            StreamOffset<String> offset = StreamOffset.create(streamKey, ReadOffset.from(fromId));
            
            List<MapRecord<String, Object, Object>> records = read(streamKey, options, offset);
            log.debug("Read {} records from stream {} starting from {}", records.size(), streamKey, fromId);
            
            return records;
        } catch (Exception e) {
            log.error("Error reading range from stream {} starting from {}: {}", streamKey, fromId, e.getMessage());
            return Collections.emptyList();
        }
    }

    private List<MapRecord<String, Object, Object>> read(
            String streamKey,
            StreamReadOptions options,
            StreamOffset<String> offset
    ) {
        try {
            // Check if stream exists first
            if (!streamExists(streamKey)) {
                log.warn("Stream {} does not exist or is empty", streamKey);
                return Collections.emptyList();
            }
            
            List<MapRecord<String, Object, Object>> records = redisTemplate.opsForStream().read(options, offset);
            log.debug("Successfully read {} records from stream {}", records != null ? records.size() : 0, streamKey);
            
            return records == null ? Collections.emptyList() : records;
        } catch (Exception e) {
            log.error("Error reading from stream {}: {}", streamKey, e.getMessage());
            return Collections.emptyList();
        }
    }

    /**
     * Blocking read: returns messages after lastId, waiting up to timeout for one.
     * Pass the ID of the last message handled, so that messages which arrive
     * between two calls are not missed.
     */
    public List<MapRecord<String, Object, Object>> readBlocking(String streamKey, String lastId, Duration timeout) {
        try {
            StreamReadOptions options = StreamReadOptions.empty().block(timeout);
            StreamOffset<String> offset = StreamOffset.create(streamKey, ReadOffset.from(lastId));
            return read(streamKey, options, offset);
        } catch (Exception e) {
            log.error("Error in blocking read from stream {}: {}", streamKey, e.getMessage());
            return Collections.emptyList();
        }
    }
    
    /** Check if stream exists and has data */
    public boolean streamExists(String streamKey) {
        try {
            StreamInfo.XInfoStream info = redisTemplate.opsForStream().info(streamKey);
            boolean exists = info.streamLength() > 0;
            log.debug("Stream {} exists: {}, length: {}", streamKey, exists, info.streamLength());
            return exists;
        } catch (Exception e) {
            log.debug("Stream {} does not exist or is empty: {}", streamKey, e.getMessage());
            return false;
        }
    }
    
    /** Get all stream keys for debugging */
    public Set<String> getAllStreamKeys() {
        try {
            return redisTemplate.keys("*");
        } catch (Exception e) {
            log.error("Error getting Redis keys: {}", e.getMessage());
            return Collections.emptySet();
        }
    }
    
    /** Get stream information for debugging */
    public Map<String, Object> getStreamInfo(String streamKey) {
        try {
            StreamInfo.XInfoStream info = redisTemplate.opsForStream().info(streamKey);

            Map<String, Object> result = new HashMap<>();
            result.put("exists", true);
            result.put("length", info.streamLength());
            result.put("radixTreeKeys", info.radixTreeKeySize());
            result.put("radixTreeNodes", info.radixTreeNodesSize());
            result.put("groups", info.groupCount());
            result.put("lastGeneratedId", info.lastGeneratedId());
            
            // Handle first and last entries safely
            info.getFirstEntry();
            result.put("firstEntry", info.getFirstEntry().toString());
            info.getLastEntry();
            result.put("lastEntry", info.getLastEntry().toString());

            return result;
        } catch (Exception e) {
            return Map.of("exists", false, "error", e.getMessage());
        }
    }
}