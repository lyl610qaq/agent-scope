package com.example.demoscope.biz.tool;

import com.example.demoscope.common.tool.FunctionTool;
import com.example.demoscope.common.tool.FunctionToolDefinition;
import java.util.List;

public interface FunctionToolRegistry {

    FunctionTool findRequired(String name);

    List<FunctionToolDefinition> definitions();
}
