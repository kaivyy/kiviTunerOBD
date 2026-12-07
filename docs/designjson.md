# kiviTunerOBD UI Design Reference (Mobile & Tablet)

> Note: Telemetry values shown in these JSON specifications (such as `Toyota Yaris 2018`, `750 RPM`, `88 °C`, and `14.2 V`) are illustrative UI mockup examples only. Production screens must use actual ECU or adapter responses and clearly distinguish unavailable or unsupported data.

## Mobile UI Reference

```json
{
  "project": "kiviTuner",
  "design_name": "Mobile OBD-II Diagnostic & Live Monitoring",
  "platform": "Android Smartphone",
  "design_type": "High-fidelity mobile application UI",
  "viewport": {
    "width": 393,
    "height": 852,
    "orientation": "portrait",
    "responsive": true,
    "target_devices": [
      "Android smartphones",
      "Small Android devices",
      "Large Android smartphones"
    ]
  },
  "design_philosophy": {
    "style": "Premium automotive diagnostic application",
    "visual_direction": "Modern, minimal, technical, sophisticated",
    "inspiration": [
      "Professional automotive diagnostic equipment",
      "Premium automotive infotainment",
      "Modern dark-mode mobile applications"
    ],
    "avoid": [
      "AI-generated looking UI",
      "Excessive neon glow",
      "Overuse of gradients",
      "Excessive glassmorphism",
      "Oversized cards",
      "Unnecessary decorative elements",
      "Gaming dashboard aesthetics",
      "Cluttered layouts"
    ]
  },
  "theme": {
    "mode": "dark",
    "background": "#090A10",
    "surface": "#14151E",
    "surface_secondary": "#1B1C27",
    "border": "#292A38",
    "text_primary": "#F5F5F7",
    "text_secondary": "#9698A8",
    "accent_color": "#9560F5",
    "accent_gradient": [
      "#A66AFF",
      "#7945D9"
    ],
    "success": "#22C55E",
    "warning": "#F59E0B",
    "danger": "#EF4444",
    "customizable_accent_color": true
  },
  "global_layout": {
    "type": "Native mobile portrait layout",
    "status_bar": "Native Android status bar",
    "header": "Compact application header",
    "content": "Vertically scrollable",
    "navigation": "Fixed bottom rounded navigation bar",
    "safe_area": true,
    "corner_radius": {
      "small": 10,
      "medium": 16,
      "large": 22,
      "navigation": 28
    }
  },
  "branding": {
    "name": "kiviTuner",
    "logo": "Minimal geometric purple K symbol",
    "font_family": "Inter or Google Sans",
    "font_weight": "Medium to semibold"
  },
  "header": {
    "height": 64,
    "left": {
      "brand": "kiviTuner",
      "connection_status": {
        "label": "Connected",
        "indicator": "Small green status dot",
        "style": "Compact rounded badge"
      }
    },
    "right": {
      "action": "Settings shortcut",
      "icon": "settings"
    },
    "restrictions": [
      "No large vehicle header",
      "No ELM327 model displayed permanently",
      "No protocol information in the header",
      "Avoid duplicated connection information"
    ]
  },
  "navigation": {
    "type": "Bottom navigation",
    "position": "Fixed bottom",
    "height": 76,
    "margin_horizontal": 12,
    "margin_bottom": 8,
    "background": "#151620",
    "border": "1px solid #30303D",
    "border_radius": 28,
    "items": [
      {
        "name": "Diagnostics",
        "icon": "stethoscope",
        "position": 1
      },
      {
        "name": "Live Data",
        "icon": "activity",
        "position": 2
      },
      {
        "name": "Dashboard",
        "icon": "house",
        "position": 3,
        "default_active": true
      },
      {
        "name": "Vehicle",
        "icon": "car-front",
        "position": 4
      },
      {
        "name": "Settings",
        "icon": "settings",
        "position": 5
      }
    ],
    "active_state": {
      "background": "Subtle accent purple",
      "icon_color": "Accent purple",
      "text_color": "#FFFFFF",
      "shape": "Rounded capsule"
    },
    "inactive_state": {
      "background": "Transparent",
      "icon_color": "#A0A0AE",
      "text_color": "#A0A0AE"
    },
    "requirements": [
      "Five navigation destinations only",
      "Dashboard remains the center item",
      "Equal navigation item widths",
      "No oversized center button",
      "No sidebar",
      "No separate adapter navigation"
    ]
  },
  "screens": {
    "dashboard": {
      "title": "Dashboard",
      "description": "Mobile overview of vehicle telemetry and diagnostic status",
      "layout": "Single-column vertical layout",
      "vehicle_card": {
        "name": "Toyota Yaris 2018",
        "engine": "1NZ-FE",
        "protocol": "OBD-II",
        "icon": "car-front",
        "style": "Compact rounded card",
        "action": "Open Vehicle Profile"
      },
      "tachometer": {
        "type": "Circular RPM gauge",
        "position": "Centered",
        "size": "Large but mobile-friendly",
        "current_value": 750,
        "unit": "RPM",
        "maximum": 8000,
        "style": "Purple accent arc with subtle red high-RPM zone",
        "center_content": [
          "Large RPM number",
          "RPM label"
        ],
        "secondary_indicators": [
          {
            "name": "Gear",
            "value": "P"
          },
          {
            "name": "Vehicle Speed",
            "value": 0,
            "unit": "km/h"
          }
        ],
        "requirements": [
          "Gauge centered horizontally",
          "Large readable RPM value",
          "Clear scale markings",
          "No excessive glow",
          "Maintain visual balance on narrow screens"
        ]
      },
      "sensor_cards": {
        "layout": "Two-column grid",
        "items": [
          {
            "name": "Engine Coolant Temperature",
            "abbreviation": "ECT",
            "value": "88",
            "unit": "°C"
          },
          {
            "name": "Intake Air Temperature",
            "abbreviation": "IAT",
            "value": "34",
            "unit": "°C"
          },
          {
            "name": "Control Module Voltage",
            "value": "14.2",
            "unit": "V"
          },
          {
            "name": "Short Term Fuel Trim",
            "abbreviation": "STFT",
            "value": "-2.3",
            "unit": "%"
          }
        ],
        "style": "Compact dark rounded cards with subtle progress indicators"
      },
      "diagnostic_summary": {
        "title": "Diagnostic Status",
        "value": "No DTCs",
        "description": "Engine system is normal",
        "status": "success",
        "action": "Open Diagnostics"
      },
      "additional_metrics": [
        {
          "name": "MAP",
          "value": "32",
          "unit": "kPa"
        },
        {
          "name": "MAF",
          "value": "2.8",
          "unit": "g/s"
        },
        {
          "name": "TPS",
          "value": "11",
          "unit": "%"
        },
        {
          "name": "LTFT",
          "value": "+3.1",
          "unit": "%"
        }
      ],
      "requirements": [
        "Prioritize RPM visibility",
        "Avoid unnecessary metric duplication",
        "Keep cards compact",
        "Allow vertical scrolling",
        "Keep bottom navigation fixed"
      ]
    },
    "live_data": {
      "title": "Live Data",
      "description": "Real-time OBD-II sensor monitoring",
      "header": {
        "title": "Live Data",
        "action": "More options"
      },
      "view_selector": [
        "List",
        "Graph",
        "Gauge",
        "Record"
      ],
      "default_view": "List",
      "search": {
        "placeholder": "Search parameter (e.g. RPM, MAP, TPS)",
        "filter_button": true
      },
      "parameter_list": [
        {
          "name": "Engine RPM",
          "pid": "010C",
          "value": 750,
          "unit": "rpm",
          "selected": true
        },
        {
          "name": "Vehicle Speed",
          "pid": "010D",
          "value": 0,
          "unit": "km/h",
          "selected": true
        },
        {
          "name": "Coolant Temperature",
          "abbreviation": "ECT",
          "pid": "0105",
          "value": 88,
          "unit": "°C",
          "selected": true
        },
        {
          "name": "Intake Air Temperature",
          "abbreviation": "IAT",
          "pid": "010F",
          "value": 34,
          "unit": "°C",
          "selected": true
        },
        {
          "name": "Manifold Absolute Pressure",
          "abbreviation": "MAP",
          "pid": "010B",
          "value": 32,
          "unit": "kPa",
          "selected": true
        },
        {
          "name": "Mass Air Flow",
          "abbreviation": "MAF",
          "pid": "0110",
          "value": 2.8,
          "unit": "g/s",
          "selected": false
        },
        {
          "name": "Throttle Position",
          "abbreviation": "TPS",
          "pid": "0111",
          "value": 11,
          "unit": "%",
          "selected": false
        },
        {
          "name": "Short Term Fuel Trim",
          "abbreviation": "STFT",
          "pid": "0106",
          "value": -2.3,
          "unit": "%",
          "selected": false
        },
        {
          "name": "Long Term Fuel Trim",
          "abbreviation": "LTFT",
          "pid": "0107",
          "value": 3.1,
          "unit": "%",
          "selected": false
        }
      ],
      "visualization": {
        "type": "Small inline sparklines",
        "style": "Subtle accent-colored waveform"
      },
      "recording": {
        "primary_action": "Start Recording",
        "secondary_action": "Recording Settings",
        "export_format": [
          "CSV"
        ]
      },
      "requirements": [
        "Compact parameter rows",
        "Readable numeric values",
        "Search and filter parameters",
        "Scrollable parameter list",
        "Avoid excessively large charts",
        "Only display supported PIDs"
      ]
    },
    "diagnostics": {
      "title": "Diagnostics",
      "description": "Standard OBD-II fault detection and diagnostic operations",
      "layout": "Vertical list of rounded action cards",
      "features": [
        {
          "name": "Read DTCs",
          "description": "Read stored, pending, and permanent trouble codes",
          "mode": [
            "03",
            "07",
            "0A"
          ],
          "icon": "search"
        },
        {
          "name": "Clear DTCs",
          "description": "Erase trouble codes and reset MIL",
          "mode": "04",
          "icon": "trash-2",
          "confirmation_required": true
        },
        {
          "name": "Freeze Frame",
          "description": "View sensor data captured when a DTC was stored",
          "mode": "02",
          "icon": "snowflake"
        },
        {
          "name": "Readiness Monitor",
          "description": "Check emission monitor status",
          "mode": "01",
          "icon": "list-checks"
        },
        {
          "name": "On-Board Monitor",
          "description": "View test results",
          "mode": "06",
          "icon": "activity"
        },
        {
          "name": "O2 Sensor Test",
          "description": "Oxygen sensor monitoring results",
          "mode": "05",
          "icon": "gauge"
        },
        {
          "name": "Scan History",
          "description": "View and manage previous diagnostic reports",
          "icon": "file-text"
        }
      ],
      "requirements": [
        "Clear visual hierarchy",
        "Distinct icons",
        "Subtle status indicators",
        "Show unsupported features as unavailable",
        "Do not imply full-system diagnostics"
      ]
    },
    "vehicle": {
      "title": "Vehicle",
      "description": "Vehicle identity and OBD-II information",
      "features": [
        "Vehicle Garage",
        "Vehicle Profile",
        "VIN Information",
        "Calibration ID",
        "Calibration Verification Number",
        "Supported OBD Protocol",
        "Supported PID List",
        "Vehicle Year",
        "Manufacturer",
        "Model",
        "Engine Information"
      ],
      "actions": [
        "Add Vehicle",
        "Edit Vehicle",
        "Switch Vehicle"
      ],
      "style": "Minimal automotive profile interface"
    },
    "settings": {
      "title": "Settings",
      "description": "Application preferences and adapter configuration",
      "sections": [
        {
          "name": "Connections",
          "items": [
            "Bluetooth Adapter",
            "BLE Adapter",
            "USB OTG",
            "Wi-Fi Adapter",
            "Adapter Detection",
            "Connection Diagnostics",
            "ELM327 Configuration"
          ]
        },
        {
          "name": "Appearance",
          "items": [
            "Dark Theme",
            "Accent Color",
            "Dashboard Customization"
          ],
          "accent_color_options": [
            "Purple",
            "Blue",
            "Cyan",
            "Green",
            "Red",
            "Monochrome"
          ]
        },
        {
          "name": "Units",
          "items": [
            "Speed",
            "Temperature",
            "Pressure",
            "Distance"
          ]
        },
        {
          "name": "Data",
          "items": [
            "Diagnostic History",
            "Export CSV",
            "Backup",
            "Storage Management"
          ]
        },
        {
          "name": "Application",
          "items": [
            "Notifications",
            "Permissions",
            "About",
            "Open Source Licenses",
            "Version Information"
          ]
        }
      ]
    }
  },
  "interaction_design": {
    "navigation": "Native mobile bottom navigation",
    "scroll_behavior": "Independent vertical screen scrolling",
    "cards": "Subtle pressed states",
    "buttons": "Clear primary and secondary hierarchy",
    "live_data": "Real-time updates with stable UI rendering",
    "recording": "Visible recording state and elapsed time",
    "connection": "Persistent compact connection status"
  },
  "technical_constraints": {
    "diagnostic_scope": "Generic OBD-II through ELM327",
    "protocol_services": [
      "Mode 01",
      "Mode 02",
      "Mode 03",
      "Mode 04",
      "Mode 05",
      "Mode 06",
      "Mode 07",
      "Mode 09",
      "Mode 0A"
    ],
    "exclude_for_initial_release": [
      "OEM-specific diagnostics",
      "ABS diagnostics",
      "SRS diagnostics",
      "BCM diagnostics",
      "ECU coding",
      "ECU flashing",
      "Advanced live tuning"
    ],
    "data_integrity": [
      "Only show PIDs supported by the ECU",
      "Do not fabricate sensor readings",
      "Clearly distinguish unavailable and unsupported data",
      "Do not assume all ELM327 adapters have identical capabilities"
    ]
  },
  "accessibility": {
    "minimum_touch_target": 48,
    "readable_contrast": true,
    "dynamic_font_scaling": true,
    "large_numeric_values": true,
    "clear_status_labels": true
  },
  "final_quality": {
    "output": "Complete mobile UI design system with three primary screen mockups",
    "screens_to_render": [
      "Dashboard",
      "Live Data",
      "Diagnostics"
    ],
    "visual_quality": "Production-quality high-fidelity mobile UI",
    "consistency": "Unified typography, spacing, icons, colors and components",
    "priority": [
      "Mobile usability",
      "RPM gauge readability",
      "Diagnostic clarity",
      "Efficient live data monitoring",
      "Clean bottom navigation",
      "Professional automotive appearance"
    ]
  }
}
```

## Tablet / Automotive Head Unit UI Reference

```json
{
  "project": "kiviTuner",
  "design_name": "Automotive Diagnostic Cockpit - Tablet Edition",
  "platform": "Android Tablet / Automotive Head Unit",
  "design_type": "High-fidelity UI dashboard",
  "language": "English UI labels",
  "viewport": {
    "width": 1600,
    "height": 900,
    "orientation": "landscape",
    "responsive": true,
    "target_devices": [
      "Android tablets",
      "Android automotive head units",
      "Landscape automotive displays"
    ]
  },
  "design_philosophy": {
    "style": "Modern automotive engineering interface",
    "visual_direction": "Premium, minimal, technical, sophisticated",
    "inspiration": [
      "Modern digital automotive cockpit",
      "Professional diagnostic equipment",
      "Premium automotive infotainment systems"
    ],
    "avoid": [
      "AI-generated looking interfaces",
      "Excessive neon glow",
      "Oversized gradients",
      "Excessive glassmorphism",
      "Unnecessary decorative elements",
      "Gaming dashboard aesthetics",
      "Oversized navigation buttons",
      "Cluttered information"
    ]
  },
  "theme": {
    "mode": "dark",
    "background": "#090A10",
    "surface": "#14151E",
    "surface_secondary": "#1B1C27",
    "border": "#292A38",
    "text_primary": "#F5F5F7",
    "text_secondary": "#9698A8",
    "accent_color": "#9560F5",
    "accent_gradient": [
      "#A66AFF",
      "#7945D9"
    ],
    "success": "#22C55E",
    "warning": "#F59E0B",
    "danger": "#EF4444",
    "customizable_accent_color": true
  },
  "layout": {
    "type": "Landscape automotive dashboard",
    "header": "Minimal top header",
    "main_content": "Three-column dashboard composition",
    "navigation": "Full-width rounded bottom navigation",
    "spacing": "Consistent generous spacing",
    "alignment": "RPM gauge must be mathematically centered horizontally and visually centered in the main dashboard area"
  },
  "header": {
    "height": 76,
    "left": {
      "brand": {
        "name": "kiviTuner",
        "logo": "Minimal geometric K icon",
        "typography": "Modern sans-serif",
        "font_weight": 600
      },
      "connection_status": {
        "label": "Connected",
        "indicator": "Small green dot",
        "style": "Compact subtle status badge"
      }
    },
    "right": {
      "vehicle": "Toyota Yaris 2018",
      "vehicle_icon": "car-front",
      "system_status": [
        "Wi-Fi indicator",
        "Current time"
      ]
    },
    "restrictions": [
      "Do not display ELM327 model in the main header",
      "Do not display protocol information in the header",
      "Do not use large vehicle cards",
      "Avoid duplicated connection information"
    ]
  },
  "dashboard": {
    "layout": "Three-column composition",
    "left_column": {
      "width": "27%",
      "widgets": [
        {
          "name": "Engine Coolant Temperature",
          "abbreviation": "ECT",
          "value": "88",
          "unit": "°C",
          "visualization": "Minimal horizontal progress indicator"
        },
        {
          "name": "Intake Air Temperature",
          "abbreviation": "IAT",
          "value": "34",
          "unit": "°C",
          "visualization": "Minimal horizontal progress indicator"
        },
        {
          "name": "Control Module Voltage",
          "abbreviation": "Control Module Voltage",
          "value": "14.2",
          "unit": "V",
          "visualization": "Minimal horizontal progress indicator"
        }
      ]
    },
    "center_column": {
      "width": "46%",
      "primary_widget": {
        "name": "Tachometer",
        "position": "Exact horizontal center",
        "size": "Large",
        "style": "Premium circular automotive instrument gauge",
        "current_value": 750,
        "unit": "RPM",
        "maximum_display": 8000,
        "secondary_value": {
          "name": "Vehicle Speed",
          "value": 0,
          "unit": "km/h"
        },
        "gauge_colors": {
          "normal": "Accent purple",
          "high_rpm": "Subtle red",
          "inactive": "#333342"
        },
        "center_content": [
          "Large RPM number",
          "RPM label",
          "Vehicle speed"
        ],
        "requirements": [
          "Gauge must be the main visual focus",
          "Perfect horizontal centering",
          "Clear tick marks and readable numbers",
          "Realistic automotive instrument design",
          "Avoid excessive glow",
          "Do not use gaming-style effects"
        ]
      }
    },
    "right_column": {
      "width": "27%",
      "widgets": [
        {
          "name": "Diagnostic Status",
          "value": "No DTCs",
          "description": "Engine system is normal",
          "status": "success"
        },
        {
          "name": "Short Term Fuel Trim",
          "abbreviation": "STFT",
          "value": "-2.3",
          "unit": "%"
        },
        {
          "name": "Readiness Monitor",
          "value": "8 / 8",
          "description": "Monitors Ready"
        }
      ]
    },
    "bottom_metrics": {
      "layout": "Five compact horizontal metric cards",
      "items": [
        {
          "name": "MAP",
          "value": "32",
          "unit": "kPa"
        },
        {
          "name": "MAF",
          "value": "2.8",
          "unit": "g/s"
        },
        {
          "name": "TPS",
          "value": "11",
          "unit": "%"
        },
        {
          "name": "LTFT",
          "value": "+3.1",
          "unit": "%"
        },
        {
          "name": "Vehicle Speed",
          "abbreviation": "VSS",
          "value": "0",
          "unit": "km/h"
        }
      ],
      "visualization": "Small subtle sparklines",
      "card_style": "Minimal dark surface with thin border"
    }
  },
  "bottom_navigation": {
    "position": "Fixed bottom",
    "height": 88,
    "width": "Full available width",
    "margin": 28,
    "shape": "Single full-width rounded pill",
    "background": "#151620",
    "border": "1px solid #30303D",
    "border_radius": 999,
    "shadow": "Very subtle",
    "items": [
      {
        "name": "Diagnostics",
        "icon": "stethoscope",
        "position": 1
      },
      {
        "name": "Live Data",
        "icon": "activity",
        "position": 2
      },
      {
        "name": "Dashboard",
        "icon": "house",
        "position": 3,
        "default_active": true,
        "alignment": "Exact center"
      },
      {
        "name": "Vehicle",
        "icon": "car-front",
        "position": 4
      },
      {
        "name": "Settings",
        "icon": "settings",
        "position": 5
      }
    ],
    "active_state": {
      "background": "Subtle accent purple",
      "indicator": "Minimal purple highlight",
      "icon_color": "Accent purple",
      "text_color": "#FFFFFF"
    },
    "inactive_state": {
      "background": "Transparent",
      "icon_color": "#A0A0AE",
      "text_color": "#A0A0AE"
    },
    "restrictions": [
      "No oversized center button",
      "Dashboard must remain the center navigation item",
      "No excessive neon",
      "No separate adapter navigation item",
      "No sidebar",
      "All five navigation items must have equal visual importance"
    ]
  },
  "interaction_design": {
    "navigation": "Five primary navigation destinations",
    "dashboard": "Live overview and quick access",
    "diagnostics": "OBD-II fault codes and diagnostic reports",
    "live_data": "Sensor monitoring, graphs, gauges and recording",
    "vehicle": "Vehicle profile, VIN and supported OBD information",
    "settings": "Adapter connection, appearance, units and preferences"
  },
  "technical_constraints": {
    "diagnostic_scope": "Generic OBD-II through ELM327",
    "data_source": "Illustrative sample telemetry",
    "do_not_assume": [
      "ABS diagnostics",
      "SRS diagnostics",
      "BCM diagnostics",
      "OEM-specific ECU coding",
      "ECU flashing"
    ]
  },
  "typography": {
    "font_family": "Inter or Google Sans",
    "headings": "Medium to semibold",
    "body": "Regular",
    "numeric_values": "Tabular numerals",
    "rpm_value": "Large bold typography",
    "avoid": [
      "Excessively bold text",
      "Decorative fonts",
      "Tiny labels"
    ]
  },
  "final_quality": {
    "rendering": "High fidelity",
    "visual_quality": "Professional production-ready UI concept",
    "consistency": "Consistent spacing, borders, typography and iconography",
    "priority": [
      "RPM centering",
      "Information readability",
      "Clean hierarchy",
      "Automotive cockpit appearance",
      "Minimal rounded navigation",
      "Functional clarity"
    ],
    "output": "One complete landscape tablet dashboard mockup"
  }
}
```
